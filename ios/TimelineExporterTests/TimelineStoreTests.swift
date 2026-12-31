import XCTest
@testable import TimelineExporter

/// Runs inside the app (hosted test), so Bundle.main is the app bundle and the
/// Shared.xcframework linked into the app is the one exercised.
@MainActor
final class TimelineStoreTests: XCTestCase {
    private var sampleURL: URL!

    override func setUp() async throws {
        let bundled = try XCTUnwrap(Bundle.main.url(forResource: "sample-timeline", withExtension: "json"))
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        sampleURL = dir.appendingPathComponent("Timeline.json")
        try FileManager.default.copyItem(at: bundled, to: sampleURL)
    }

    func testOpensTheSampleThroughTheSharedCore() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        XCTAssertEqual(store.phase, .loaded)
        let core = try XCTUnwrap(store.timeline)
        XCTAssertEqual(core.pointCount, 3)
        XCTAssertEqual(core.segmentCount, 1)
        XCTAssertEqual(store.filteredCount, 3)
        XCTAssertEqual(store.fileName, "Timeline.json")
        // The distance is Google's own, from activity segments; the sample has none.
        XCTAssertEqual(store.totalDistance, 0)
    }

    /// The map image's folder, as the text exports': each new file clears
    /// out the one before, so shared images do not pile up in tmp.
    func testAFreshTemporaryDirectoryIsEmptied() throws {
        let first = try TimelineStore.freshTemporaryDirectory("FreshDirectoryTest")
        let old = first.appendingPathComponent("old.png")
        try Data([1, 2, 3]).write(to: old)
        let again = try TimelineStore.freshTemporaryDirectory("FreshDirectoryTest")
        XCTAssertEqual(again, first)
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path(percentEncoded: false)))
        try? FileManager.default.removeItem(at: again)
    }

    func testNotATimelineFileIsReportedAsSuch() async throws {
        let url = sampleURL.deletingLastPathComponent().appendingPathComponent("other.json")
        try Data(#"{"hello": "world"}"#.utf8).write(to: url)
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: url)
        XCTAssertEqual(store.phase, .failed(wrongFile: true, errorClass: "", message: nil))
        XCTAssertNil(store.timeline)
    }

    /// The sample moved by [days], as another phone's export would be.
    private func anotherFile(_ name: String, days: Int) throws -> URL {
        let text = try String(contentsOf: sampleURL, encoding: .utf8)
        let day = try XCTUnwrap(text.firstMatch(of: #/(\d{4}-\d{2})-(\d{2})T/#))
        let moved = String(format: "%02d", (Int(day.2) ?? 1) % 20 + days)
        let url = sampleURL.deletingLastPathComponent().appendingPathComponent(name)
        try text.replacingOccurrences(of: "\(day.1)-\(day.2)T", with: "\(day.1)-\(moved)T")
            .write(to: url, atomically: true, encoding: .utf8)
        return url
    }

    func testSeveralFilesOpenAsOneAndCanBeTakenOut() async throws {
        let bad = sampleURL.deletingLastPathComponent().appendingPathComponent("other.json")
        try Data(#"{"hello": "world"}"#.utf8).write(to: bad)
        let second = try anotherFile("Second.json", days: 5)
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(urls: [sampleURL, second, bad], replace: true)
        XCTAssertEqual(store.phase, .loaded)
        let files = try XCTUnwrap(store.files)
        XCTAssertEqual(files.openedCount, 2)
        XCTAssertEqual(files.failedCount, 1)
        XCTAssertNil(store.fileName)
        XCTAssertEqual(store.timeline?.pointCount, 6)
        XCTAssertEqual(files.files.map(\.problem), [nil, nil, .notTimeline])

        await store.remove(files.files[0])
        XCTAssertEqual(store.timeline?.pointCount, 3)
        XCTAssertEqual(store.fileName, "Second.json")
        let left = try XCTUnwrap(store.files)
        XCTAssertFalse(left.canRemove(left.files[0]))
        XCTAssertTrue(left.canRemove(left.files[1]))
    }

    func testTheSameFileAgainAddsNothing() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        await store.open(urls: [sampleURL], replace: false)
        XCTAssertEqual(store.timeline?.pointCount, 3)
        XCTAssertEqual(store.files?.repeatedPoints, 3)
        XCTAssertEqual(store.files?.conflictDays, 0)
    }

    func testAFailedReplacementKeepsWhatWasOpen() async throws {
        let bad = sampleURL.deletingLastPathComponent().appendingPathComponent("other.json")
        try Data(#"{"hello": "world"}"#.utf8).write(to: bad)
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        store.setMovingOnly(true)
        store.setContentKind(.places)
        let core = store.timeline
        await store.open(urls: [bad], replace: true)
        XCTAssertEqual(store.phase, .loaded)
        XCTAssertTrue(store.timeline === core)
        XCTAssertEqual(store.files?.keptPrevious, true)
        XCTAssertEqual(store.fileName, "Timeline.json")
        XCTAssertTrue(store.filter.movingOnly)
        XCTAssertEqual(store.contentKind, .places)
    }

    func testStatisticsAreCountedAndExported() async throws {
        let settings = InMemorySettingsStore()
        let store = TimelineStore(settings: settings)
        await store.open(url: sampleURL)
        let statistics = try XCTUnwrap(store.statistics)
        let year = try XCTUnwrap(statistics.years.last)
        let months = statistics.months(of: year.year)
        XCTAssertEqual(months.count, 12)
        XCTAssertEqual(statistics.all?.daysWithData, store.dayCount)
        XCTAssertEqual(statistics.years.reduce(0) { $0 + $1.daysWithData }, store.dayCount)
        XCTAssertEqual(months.reduce(0) { $0 + $1.daysWithData }, year.daysWithData)
        // No visits in the sample: a dash, not a nought.
        XCTAssertEqual(StatText.figure(year, .places, flights: true), "—")

        // The CSV has the whole year, a row a month, under its own name.
        await store.exportStatistics(year: year.year)
        let pending = try XCTUnwrap(store.pendingExport)
        XCTAssertEqual(pending.url.lastPathComponent, "Timeline_statistics_\(year.year)_months.csv")
        let rows = try String(contentsOf: pending.url, encoding: .utf8)
            .split(whereSeparator: \.isNewline)
        XCTAssertEqual(rows.count, 13)
        store.finishSave(savedAs: "a.csv")
        XCTAssertEqual(store.statisticsMessage?.failed, false)
        XCTAssertEqual(store.exportState, .idle, "step 4 has nothing to say about it")

        // On the map: the period's days, every point of them.
        let month = try XCTUnwrap(months.first { $0.hasData })
        store.setContentKind(.places)
        store.showOnMap(month)
        await store.recount()
        XCTAssertEqual(store.contentKind, .track)
        XCTAssertEqual(store.filteredCount, store.timeline?.pointCount)

        store.statisticsFlights = false
        XCTAssertFalse(TimelineStore(settings: settings).statisticsFlights)
    }

    func testTheStatisticsSheetIsWideOnlyWhereTwoColumnsFit() {
        XCTAssertNil(StatisticsSheetSizing.size(window: CGSize(width: 402, height: 874)))
        XCTAssertNil(StatisticsSheetSizing.size(window: CGSize(width: 683, height: 1032)))
        XCTAssertEqual(StatisticsSheetSizing.size(window: CGSize(width: 1032, height: 1376))?.width, 976)
        XCTAssertEqual(StatisticsSheetSizing.size(window: CGSize(width: 1376, height: 1032))?.width, 1040)
    }

    func testARangeOutsideTheDataMatchesNothing() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        let day = Date(timeIntervalSince1970: 1_000_000_000)
        store.setRange(Calendar.current.dayRange(from: day, to: day))
        await store.recount()
        XCTAssertEqual(store.filteredCount, 0)
        await store.export(.gpx)
        XCTAssertEqual(store.exportState, .nothing(.track))
        XCTAssertNil(store.pendingExport)
    }

    func testEveryFormatExportsToATemporaryFile() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        for format in ExportFormatChoice.allCases {
            await store.export(format)
            let pending = try XCTUnwrap(store.pendingExport, format.rawValue)
            XCTAssertEqual(pending.count, 3)
            XCTAssertEqual(pending.url.pathExtension, format.fileExtension)
            XCTAssertTrue(pending.url.lastPathComponent.hasPrefix("Timeline"))
            let text = try String(contentsOf: pending.url, encoding: .utf8)
            XCTAssertFalse(text.isEmpty)
            store.finishSave(savedAs: "copy.\(format.fileExtension)")
            XCTAssertEqual(store.exportState, .saved(kind: .track, count: 3, fileName: "copy.\(format.fileExtension)"))
            XCTAssertFalse(FileManager.default.fileExists(atPath: pending.url.path(percentEncoded: false)))
        }
    }

    func testTheSavedFolderIsNamedOnlyWhenFilesWouldShowThatName() {
        func folder(_ path: String) -> String? { SavedLocation.folderName(of: URL(fileURLWithPath: path)) }
        let onMyPhone = "/private/var/mobile/Containers/Shared/AppGroup/0D8E4C1A-6B2F-4E8B-9C3D-2A1B5F7E9D01/File Provider Storage"
        XCTAssertEqual(folder("\(onMyPhone)/Trips 2026/Timeline.gpx"), "Trips 2026")
        XCTAssertNil(folder("\(onMyPhone)/Timeline.gpx"))
        let iCloud = "/private/var/mobile/Library/Mobile Documents/com~apple~CloudDocs"
        XCTAssertEqual(folder("\(iCloud)/Timeline.gpx"), "iCloud Drive")
        XCTAssertEqual(folder("\(iCloud)/Downloads/Timeline.gpx"), "Downloads")
        XCTAssertNil(folder("/x/File Provider Storage/0D8E4C1A-6B2F-4E8B-9C3D-2A1B5F7E9D01/Timeline.gpx"))
        XCTAssertNil(folder("/x/1AbCdEfGhIjKlMnOpQrStUvWxYz012345/Timeline.gpx"))
    }

    func testFinishSaveKeepsTheFolder() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        await store.export(.gpx)
        store.finishSave(savedAs: "a.gpx", folder: "Downloads")
        XCTAssertEqual(store.exportState, .saved(kind: .track, count: 3, fileName: "a.gpx", folder: "Downloads"))
    }

    func testTheFilterIsRememberedForTheNextFile() async throws {
        let settings = InMemorySettingsStore()
        let store = TimelineStore(settings: settings)
        await store.open(url: sampleURL)
        store.setMovingOnly(true)
        store.setTimeOfDay(TimeWindow(start: 22 * 60, end: 6 * 60))
        store.colorByDay = true

        let again = TimelineStore(settings: settings)
        XCTAssertTrue(again.colorByDay)
        await again.open(url: sampleURL)
        XCTAssertTrue(again.filter.movingOnly)
        XCTAssertEqual(again.filter.timeOfDay, TimeWindow(start: 22 * 60, end: 6 * 60))
    }

    func testAWholeDayWindowIsNoWindow() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        store.setTimeOfDay(TimeWindow(start: 0, end: 1440))
        XCTAssertNil(store.filter.timeOfDay)
    }

    func testTheMapLineFollowsTheTrack() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        XCTAssertEqual(store.mapLine.latitudes.count, 3)
        XCTAssertEqual(store.mapLine.pieces.count, 1)
        XCTAssertEqual(store.mapLine.pieces.first?.range, 0..<3)

        let day = Date(timeIntervalSince1970: 1_000_000_000)
        store.setRange(Calendar.current.dayRange(from: day, to: day))
        await store.recount()
        XCTAssertTrue(store.mapLine.isEmpty)
    }

    func testTheMapImageGetsTheLineAndItsStatistics() async throws {
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: sampleURL)
        XCTAssertTrue(store.canMakeMapImage)
        let content = await store.mapImageContent()
        XCTAssertEqual(content.line, store.mapLine)
        let stats = try XCTUnwrap(content.stats)
        XCTAssertLessThanOrEqual(stats.firstDay, stats.lastDay)
        XCTAssertGreaterThanOrEqual(stats.dayCount, 1)
        XCTAssertGreaterThan(stats.distanceMeters, 0)
        XCTAssertEqual(content.placeCount, 0)

        store.setContentKind(.places)
        XCTAssertFalse(store.canMakeMapImage)
    }

    func testASampleWithoutVisitsHasNoPlacesOrTrips() async throws {
        let suite = "PlacesTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = TimelineStore(settings: InMemorySettingsStore(), labels: PlaceLabels(defaults))
        await store.open(url: sampleURL)

        store.setContentKind(.places)
        await store.recount()
        XCTAssertTrue(store.places.isEmpty)
        XCTAssertTrue(store.mapLine.isEmpty)
        await store.export(.kml)
        XCTAssertEqual(store.exportState, .nothing(.places))

        store.setContentKind(.trips)
        await store.recount()
        XCTAssertTrue(store.visibleTrips.isEmpty)
        await store.export(.gpx)
        XCTAssertEqual(store.exportState, .nothing(.trips))
        XCTAssertNil(store.pendingExport)
    }

    /// Previewing a trip and marking trips for export are two states: one never sets the other.
    func testPreviewingATripIsNotMarkingItAndAHiddenTripIsNotPreviewed() async throws {
        let bundled = try XCTUnwrap(Bundle.main.url(forResource: "timeline_demo", withExtension: "json"))
        let store = TimelineStore(settings: InMemorySettingsStore())
        await store.open(url: bundled)
        store.setContentKind(.trips)
        await store.recount()
        let trips = store.visibleTrips
        guard trips.count >= 2 else { throw XCTSkip("the demo has fewer than two trips") }
        let newest = trips[0]
        let older = trips[1]

        store.clearCheckedTrips()
        store.setTrip(newest.key, checked: true)
        store.selectTrip(older.key)
        XCTAssertEqual(store.previewedTrip, older.key)
        XCTAssertEqual(store.exportTripKeys, [newest.key], "previewing marks nothing")

        // A range that lists only the newest trip: the older one leaves the map too.
        store.setRange(Calendar.current.dayRange(from: newest.startDay, to: newest.endDay))
        await store.recount()
        if !store.visibleTrips.contains(where: { $0.key == older.key }) {
            XCTAssertNil(store.previewedTrip)
        }

        store.checkAllTrips()
        XCTAssertTrue(store.exportTripKeys.isEmpty, "every visible trip ticked: the core's 'all'")
    }
}

final class PlaceLabelsTests: XCTestCase {
    func testLabelsPersistAndFallBack() throws {
        let suite = "PlaceLabelsTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let place = PlaceItem(
            key: "ChIJ1", placeId: "ChIJ1", latitude: 48.85, longitude: 2.29, name: nil, address: nil,
            visits: 2, lastVisit: Date(), totalSeconds: 3600, isHome: false, isWork: false,
            coordinates: "48.85000, 2.29000", mapsURL: nil
        )
        let labels = PlaceLabels(defaults)
        XCTAssertEqual(labels.displayName(place), "48.85000, 2.29000")
        labels.set("ChIJ1", "  Gym  ")
        XCTAssertEqual(PlaceLabels(defaults).displayName(place), "Gym")
        labels.set("ChIJ1", " ")
        XCTAssertNil(PlaceLabels(defaults)["ChIJ1"])
    }
}

final class SettingsTests: XCTestCase {
    func testUserDefaultsRoundTrip() throws {
        let suite = "SettingsTests-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = UserDefaultsSettingsStore(defaults)

        var s = RememberedSettings()
        let day = Date(timeIntervalSince1970: 1_750_000_000)
        s.filter.range = Calendar.current.dayRange(from: day, to: day)
        s.filter.movements = [.walking, .cycling]
        s.filter.dropRepeated = true
        s.filter.timeOfDay = TimeWindow(start: 360, end: 720)
        s.shareInstead = true
        s.statisticsFlights = false
        store.save(s)

        let loaded = store.load()
        XCTAssertEqual(loaded.filter.movements, [.walking, .cycling])
        XCTAssertEqual(loaded.filter.timeOfDay, TimeWindow(start: 360, end: 720))
        XCTAssertTrue(loaded.filter.dropRepeated)
        XCTAssertFalse(loaded.filter.movingOnly)
        XCTAssertTrue(loaded.shareInstead)
        XCTAssertFalse(loaded.statisticsFlights)
        let range = try XCTUnwrap(loaded.filter.range)
        XCTAssertEqual(range.lowerBound.timeIntervalSince1970, s.filter.range!.lowerBound.timeIntervalSince1970, accuracy: 0.001)

        store.save(RememberedSettings())
        XCTAssertEqual(store.load(), RememberedSettings())
    }

    func testARememberedRangeMissingTheFileIsDropped() {
        var s = RememberedSettings()
        let old = Date(timeIntervalSince1970: 1_000_000_000)
        s.filter.range = Calendar.current.dayRange(from: old, to: old)
        s.filter.movements = Set(Movement.allCases)
        let first = Date(timeIntervalSince1970: 1_700_000_000)
        let f = s.filter(dataFirst: first, dataLast: first.addingTimeInterval(86_400))
        XCTAssertNil(f.range)
        XCTAssertNil(f.movements)
    }

    func testLastDaysEndsOnTheAnchorDay() {
        let cal = Calendar.current
        let anchor = cal.date(from: DateComponents(year: 2025, month: 6, day: 30, hour: 15))!
        let r = cal.lastDays(7, endingAt: anchor)
        XCTAssertEqual(cal.component(.day, from: r.lowerBound), 24)
        XCTAssertEqual(cal.component(.day, from: r.upperBound), 30)
    }
}
