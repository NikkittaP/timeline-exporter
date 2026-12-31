import Foundation
import Observation

/// The app's state: the open file, the filter, the export in progress. The
/// counterpart of the Android TimelineViewModel. Heavy work (parse, filter
/// counts, export) runs off the main thread; results land back here.
@Observable
@MainActor
final class TimelineStore {
    enum Phase: Equatable {
        case idle
        case loading(LoadProgressInfo?)
        case loaded
        /// [wrongFile]: the friendly "not a Timeline file" message, no detail;
        /// [outOfMemory]: "not enough memory", for a file that is likely fine.
        case failed(wrongFile: Bool, outOfMemory: Bool = false, errorClass: String, message: String?)
    }

    enum ExportState: Equatable {
        case idle
        case working
        /// Saved where the user picked; [fileName] is what they named it and
        /// [folder] the folder it went to, when the path gives a readable name.
        case saved(kind: ContentKind, count: Int, fileName: String?, folder: String? = nil)
        /// Handed to the share sheet; nothing was saved by us.
        case shared(kind: ContentKind, count: Int, formatName: String)
        /// Nothing to write: no points, no trips or no places.
        case nothing(ContentKind)
        case failed(formatName: String, detail: String)
    }

    /// A file written to the temporary directory, waiting for the save
    /// dialog or the share sheet.
    struct PendingExport: Identifiable, Equatable {
        let url: URL
        let count: Int
        let kind: ContentKind
        let format: ExportFormatChoice
        let share: Bool
        /// The statistics' CSV: what became of it is said on their own screen.
        var isStatistics = false
        var id: URL { url }
    }

    private(set) var phase: Phase = .idle
    private(set) var timeline: CoreTimeline?
    /// The open files; [timeline] is what they make together.
    private(set) var files: FileSet?
    /// A file was taken out and the rest are being merged.
    private(set) var merging = false
    /// The only open file's name; nil with several.
    var fileName: String? { files?.onlyName }
    private(set) var dayCount = 0
    private(set) var totalDistance = 0.0

    private(set) var filter = FilterState()
    private(set) var filteredCount = 0
    private(set) var breakdown: [MovementStat] = []
    private(set) var availableMovements: [Movement] = []

    /// Months and years of the loaded data, or nil until they are counted.
    /// That starts once the file is on screen, so opening one takes no longer.
    private(set) var statistics: CoreStatistics?

    /// How the last export of the statistics went.
    struct StatisticsMessage: Equatable {
        let text: String
        let failed: Bool
    }
    private(set) var statisticsMessage: StatisticsMessage?

    private(set) var exportState: ExportState = .idle
    var pendingExport: PendingExport?

    // The Track / Trips / Places switch and what it shows.
    private(set) var contentKind: ContentKind = .track
    private(set) var tripList = TripListData()
    private(set) var places: [PlaceItem] = []
    /// The trip on the map; nil is every trip step 3 writes.
    private(set) var selectedTrip: Int64?
    /// Unticked, so left out of the export. Every trip starts ticked: a tick
    /// means "exported", as in any list of checkboxes, and a trip a new date
    /// range brings in arrives ticked too.
    private(set) var excludedTrips: Set<Int64> = []
    private(set) var selectedPlace: String?
    /// The day picked in the map's legend (epoch day); nil shows every day.
    private(set) var selectedDay: Int64?
    /// What the map draws for Track and Trips.
    private(set) var mapLine = MapLine()
    /// Where the user left the map, shared by the small and full-screen maps.
    let mapCamera = MapCameraMemory()
    /// Bumped when a rename lands, so views showing names refresh.
    private(set) var labelsVersion = 0
    let labels: PlaceLabels

    var includeContainers: Bool {
        didSet {
            persist { $0.includeContainers = includeContainers }
            scheduleRecount()
        }
    }

    var colorByDay: Bool {
        didSet {
            persist { $0.colorByDay = colorByDay }
            scheduleRecount()
        }
    }

    var shareInstead: Bool {
        didSet { persist { $0.shareInstead = shareInstead } }
    }

    var separateTripFiles: Bool {
        didSet { persist { $0.separateTripFiles = separateTripFiles } }
    }

    var statisticsFlights: Bool {
        didSet { persist { $0.statisticsFlights = statisticsFlights } }
    }

    private let settings: SettingsStore
    private var remembered: RememberedSettings
    private var loadGeneration = 0
    private var countTask: Task<Void, Never>?

    init(settings: SettingsStore = UserDefaultsSettingsStore(), labels: PlaceLabels = PlaceLabels()) {
        self.settings = settings
        self.labels = labels
        let r = settings.load()
        remembered = r
        colorByDay = r.colorByDay
        shareInstead = r.shareInstead
        separateTripFiles = r.separateTripFiles
        includeContainers = r.includeContainers
        statisticsFlights = r.statisticsFlights
    }

    // MARK: Loading

    /// The bundled demo history (made-up trips), for a first look without a
    /// Timeline of one's own, and for App Review. Opened from a temporary copy
    /// so it reads like any other file.
    func openSample() async {
        guard let bundled = Bundle.main.url(forResource: "timeline_demo", withExtension: "json") else { return }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("sample-timeline.json")
        try? FileManager.default.removeItem(at: url)
        guard (try? FileManager.default.copyItem(at: bundled, to: url)) != nil else { return }
        await open(url: url)
    }

    /// One file in place of what is open: from the Files app, or the sample.
    func open(url: URL) async {
        await open(urls: [url], replace: true)
    }

    /// Read [urls] and show them beside the open files, or in their place when
    /// [replace]. Returns when they are loaded or have failed. What is open is
    /// let go only once the new data is ready: when nothing opens, it stays.
    func open(urls: [URL], replace: Bool) async {
        guard !urls.isEmpty else { return }
        loadGeneration += 1
        let generation = loadGeneration
        let previous = files
        phase = .loading(nil)
        exportState = .idle
        pendingExport = nil

        let outcome = await Task.detached(priority: .userInitiated) {
            FileSet.open(urls: urls, previous: previous, replace: replace) { info in
                Task { @MainActor [weak self] in
                    guard let self, self.loadGeneration == generation, case .loading = self.phase else { return }
                    self.phase = .loading(info)
                }
            }
        }.value
        guard generation == loadGeneration else { return }

        switch outcome {
        case .opened(let files):
            await show(files, generation: generation)
        case .failed(let file):
            switch file.outcome {
            case .wrongFile, .opened:
                phase = .failed(wrongFile: true, errorClass: "", message: nil)
            case .outOfMemory:
                phase = .failed(wrongFile: false, outOfMemory: true, errorClass: "OutOfMemoryError", message: nil)
            case .failed(let errorClass, let message):
                phase = .failed(wrongFile: false, errorClass: errorClass, message: message)
            }
        }
    }

    /// Take [file] out, and put the timeline together again from the others.
    func remove(_ file: TimelineFile) async {
        guard let files, files.canRemove(file), !merging else { return }
        merging = true
        defer { merging = false }
        let generation = loadGeneration
        let left = await Task.detached(priority: .userInitiated) { files.without(file) }.value
        guard generation == loadGeneration else { return }
        await show(left, generation: generation)
    }

    private func show(_ new: FileSet, generation: Int) async {
        let core = new.core
        // The same data with another list of failures: nothing to work out.
        if core === timeline {
            files = new
            phase = .loaded
            return
        }
        let summary = await Task.detached(priority: .userInitiated) {
            (core.dayCount, core.totalDistanceMeters, core.availableMovements(), core.tripList())
        }.value
        guard generation == loadGeneration else { return }
        // Other files are a new subject; files added or taken out leave the
        // user where they were.
        let before = Set((files?.files ?? []).map(\.id))
        let related = new.files.contains { before.contains($0.id) }
        let kind = contentKind
        resetContent()
        if related { contentKind = kind }
        exportState = .idle
        dayCount = summary.0
        totalDistance = summary.1
        availableMovements = summary.2
        tripList = summary.3
        files = new
        statistics = nil
        statisticsMessage = nil
        timeline = core
        // The remembered filter goes on before the screen shows the file,
        // so the first count it shows is already the filtered one.
        filter = remembered.filter(dataFirst: core.firstPoint, dataLast: core.lastPoint)
        filteredCount = core.pointCount
        phase = .loaded
        await recount()
        let counted = await Task.detached(priority: .userInitiated) { core.statistics() }.value
        guard core === timeline else { return }
        statistics = counted
    }

    /// Back to the start screen (the file stays wherever it was).
    func close() {
        loadGeneration += 1
        phase = .idle
        timeline = nil
        files = nil
        statistics = nil
        statisticsMessage = nil
        exportState = .idle
        pendingExport = nil
        resetContent()
    }

    private func resetContent() {
        tripList = TripListData()
        places = []
        selectedTrip = nil
        excludedTrips = []
        selectedPlace = nil
        selectedDay = nil
        mapLine = MapLine()
    }

    // MARK: Filter

    func setRange(_ range: ClosedRange<Date>?) {
        update { $0.range = range }
    }

    /// Every filter back to "no constraint".
    func resetFilters() {
        update { $0 = FilterState() }
    }

    /// The range in force: the filter's, or the whole file's when it has none.
    var effectiveRange: ClosedRange<Date>? {
        if let r = filter.range { return r }
        guard let first = timeline?.firstPoint, let last = timeline?.lastPoint, first <= last else { return nil }
        return first...last
    }

    /// The Movement row's one line, as on Android.
    var movementSummary: String {
        let on = availableMovements.filter { isMovementOn($0) }
        let meters = breakdown.filter { isMovementOn($0.movement) }.reduce(0) { $0 + $1.meters }
        return MovementSummary.text(
            selected: on, available: availableMovements, meters: meters,
            movingOnly: filter.movingOnly, places: places.count
        )
    }

    /// Tick or untick one movement group. nil ("everything") becomes every
    /// available group but this one; ticking every available group goes back
    /// to nil; ticking none is kept, and matches nothing, as on Android.
    func setMovement(_ m: Movement, enabled: Bool) {
        let available = Set(availableMovements)
        update { f in
            var current = f.movements ?? available
            if enabled { current.insert(m) } else { current.remove(m) }
            f.movements = current.isSuperset(of: available) ? nil : current
        }
    }

    func isMovementOn(_ m: Movement) -> Bool {
        filter.movements?.contains(m) ?? true
    }

    func setMovingOnly(_ on: Bool) {
        update { $0.movingOnly = on }
    }

    func setDropRepeated(_ on: Bool) {
        update { $0.dropRepeated = on }
    }

    /// A whole-day window is stored as none: it keeps everything.
    func setTimeOfDay(_ window: TimeWindow?) {
        update { $0.timeOfDay = (window?.isWholeDay ?? true) ? nil : window }
    }

    private func update(_ change: (inout FilterState) -> Void) {
        var f = filter
        change(&f)
        guard f != filter else { return }
        filter = f
        exportState = .idle
        persist { $0.filter = f }
        scheduleRecount()
    }

    private func scheduleRecount() {
        countTask?.cancel()
        countTask = Task { await recount() }
    }

    private func persist(_ change: (inout RememberedSettings) -> Void) {
        var r = remembered
        change(&r)
        guard r != remembered else { return }
        remembered = r
        settings.save(r)
    }

    /// Recompute what depends on the filter and the switch, off the main thread.
    func recount() async {
        guard let core = timeline else { return }
        let f = filter
        let kind = contentKind
        let color = colorByDay
        let containers = includeContainers
        let tripKeys = mapTripKeys
        let result = await Task.detached(priority: .userInitiated) { () -> (Int, [MovementStat], [PlaceItem], MapLine) in
            let line: MapLine
            switch kind {
            case .track: line = core.mapTrack(f, colorByDay: color)
            case .trips: line = core.mapTrips(f, keys: tripKeys)
            case .places: line = MapLine()
            }
            return (core.filteredCount(f), core.breakdown(f), core.places(f, includeContainers: containers), line)
        }.value
        guard !Task.isCancelled, f == filter, kind == contentKind, color == colorByDay,
              containers == includeContainers, tripKeys == mapTripKeys, core === timeline else { return }
        filteredCount = result.0
        breakdown = result.1
        places = result.2
        mapLine = result.3
        if let day = selectedDay, !mapLine.days.contains(where: { $0.epochDay == day }) {
            selectedDay = nil
        }
        if let key = selectedPlace, !places.contains(where: { $0.key == key }) {
            selectedPlace = nil
        }
    }

    // MARK: Statistics

    /// The period's days as the date filter, on the Track.
    func showOnMap(_ period: StatPeriod) {
        setContentKind(.track)
        setRange(period.range)
    }

    /// The months of [year], or a row for each year when it is nil, as a CSV
    /// for the save dialog or the share sheet, whichever step 4 is set to.
    func exportStatistics(year: Int?) async {
        guard let statistics else { return }
        statisticsMessage = nil
        let share = shareInstead
        let result: Result<URL, Error> = await Task.detached(priority: .userInitiated) {
            Result {
                let (name, text) = statistics.csv(year: year)
                let url = try Self.freshTemporaryDirectory("Statistics").appendingPathComponent(name)
                try Data(text.utf8).write(to: url)
                return url
            }
        }.value
        guard statistics === self.statistics else { return }
        switch result {
        case .success(let url):
            pendingExport = PendingExport(url: url, count: 0, kind: contentKind, format: .csv, share: share,
                                          isStatistics: true)
        case .failure(let error):
            statisticsMessage = StatisticsMessage(
                text: L.f("export_error_generic", "CSV", Self.describe(error)), failed: true
            )
        }
    }

    func clearStatisticsMessage() {
        statisticsMessage = nil
    }

    // MARK: Map image

    /// Whether the Map image has something to draw: the track or trips view
    /// with a line on the map.
    var canMakeMapImage: Bool {
        contentKind != .places && !mapLine.isEmpty
    }

    /// The line on the map now, with its statistics, for the Map image.
    /// Places are counted only in the track view, where the place list
    /// describes the same selection the route does. [wanted] is the image's
    /// own colour-by-day switch for the track; nil takes the map's line as is.
    func mapImageContent(colorByDay wanted: Bool? = nil) async -> (line: MapLine, stats: ImageStats?, placeCount: Int?) {
        let current = mapLine
        guard let core = timeline else { return (current, nil, nil) }
        let f = filter
        let kind = contentKind
        let keys = mapTripKeys
        let redraw = kind == .track && wanted != nil && wanted != colorByDay
        let byDay = wanted ?? colorByDay
        let result = await Task.detached(priority: .userInitiated) { () -> (MapLine?, ImageStats?) in
            let line = redraw ? core.mapTrack(f, colorByDay: byDay) : nil
            let stats = kind == .trips ? core.tripsImageStats(f, keys: keys) : core.trackImageStats(f)
            return (line, stats)
        }.value
        return (result.0 ?? current, result.1, kind == .track ? places.count : nil)
    }

    // MARK: Trips and places

    func setContentKind(_ kind: ContentKind) {
        guard kind != contentKind else { return }
        contentKind = kind
        exportState = .idle
        scheduleRecount()
    }

    /// Trips touching the date range, newest first.
    var visibleTrips: [TripItem] {
        let trips = tripList.trips
        guard let r = filter.range else { return trips.reversed() }
        return trips.filter { $0.end >= r.lowerBound && $0.start <= r.upperBound }.reversed()
    }

    func isTripMarked(_ key: Int64) -> Bool {
        !excludedTrips.contains(key)
    }

    /// The visible trips ticked for export, newest first.
    var markedTrips: [TripItem] {
        visibleTrips.filter { !excludedTrips.contains($0.key) }
    }

    var markedTripCount: Int { markedTrips.count }

    /// Some visible trips are unticked: the export is narrower than the list.
    var tripsNarrowed: Bool {
        visibleTrips.contains { excludedTrips.contains($0.key) }
    }

    /// The keys handed to the shared core, where an empty list means every
    /// visible trip: empty while nothing is unticked, else the ticked ones.
    /// With none ticked it is empty too, so the map keeps showing every
    /// trip; export() refuses that case before it reaches the core.
    var exportTripKeys: [Int64] {
        tripsNarrowed ? markedTrips.map(\.key).sorted() : []
    }

    /// The trip shown on the map: the selected one while the date range still
    /// lists it. A trip filtered out of the list is not left drawn on the map.
    var previewedTrip: Int64? {
        guard let key = selectedTrip, visibleTrips.contains(where: { $0.key == key }) else { return nil }
        return key
    }

    /// The previewed trip alone, or what step 3 will write.
    private var mapTripKeys: [Int64] {
        if let key = previewedTrip { return [key] }
        return exportTripKeys
    }

    func selectTrip(_ key: Int64?) {
        selectedTrip = key
        scheduleRecount()
    }

    func setTrip(_ key: Int64, checked: Bool) {
        if checked { excludedTrips.remove(key) } else { excludedTrips.insert(key) }
        exportState = .idle
        if previewedTrip == nil { scheduleRecount() }
    }

    /// Ticks every trip in the list: the export writes all of them.
    func checkAllTrips() {
        excludedTrips.subtract(visibleTrips.map(\.key))
        exportState = .idle
        if previewedTrip == nil { scheduleRecount() }
    }

    /// Unticks every trip in the list, to tick a few back. Nothing is
    /// exported until one is.
    func clearCheckedTrips() {
        excludedTrips.formUnion(visibleTrips.map(\.key))
        exportState = .idle
        if previewedTrip == nil { scheduleRecount() }
    }

    func selectPlace(_ key: String?) {
        selectedPlace = key
    }

    func selectDay(_ day: Int64?) {
        selectedDay = day
    }

    func rename(_ key: String, to label: String?) {
        labels.set(key, label)
        labelsVersion += 1
    }

    func displayName(_ p: PlaceItem) -> String {
        _ = labelsVersion
        return labels.displayName(p)
    }

    // MARK: Export

    /// The label written inside the file: "Google Timeline 1 Jun 2025 — 7 Jun 2025, 07:00–19:00".
    var trackName: String {
        let rangePart: String
        let checked = contentKind == .trips && tripsNarrowed ? markedTrips : []
        if let first = checked.min(by: { $0.start < $1.start }), let last = checked.max(by: { $0.end < $1.end }) {
            rangePart = L.f("track_name_date_range", Fmt.date(first.startDay), Fmt.date(last.endDay))
        } else if let r = filter.range {
            rangePart = L.f("track_name_date_range", Fmt.date(r.lowerBound), Fmt.date(r.upperBound))
        } else {
            rangePart = L.s("track_name_full_range")
        }
        let described: String
        if let w = filter.timeOfDay {
            described = L.f("track_name_time_window", rangePart, Fmt.minuteOfDay(w.start), Fmt.minuteOfDay(w.end))
        } else {
            described = rangePart
        }
        switch contentKind {
        case .track: return L.f("track_name", described)
        case .trips: return L.f("track_name_trips", described)
        case .places: return L.f("track_name_places", described)
        }
    }

    /// Whether the export is a ZIP with a file per trip. With one trip there
    /// is nothing to separate, and it stays a plain file.
    var exportsTripFiles: Bool {
        contentKind == .trips && separateTripFiles && markedTripCount > 1
    }

    /// Write the filtered track in [format] to a temporary file, then hand it
    /// to the save dialog or the share sheet (pendingExport).
    func export(_ format: ExportFormatChoice) async {
        guard let core = timeline else { return }
        let kind = contentKind
        let empty: Bool
        switch kind {
        case .track: empty = filteredCount == 0
        case .trips: empty = markedTrips.isEmpty
        case .places: empty = places.isEmpty
        }
        if empty {
            exportState = .nothing(kind)
            return
        }
        exportState = .working
        // A file opened or the screen closed while this one writes: its
        // result belongs to a file no longer shown, so it is dropped rather
        // than putting the old file's save dialog over the new one.
        let generation = loadGeneration
        let f = filter
        let name = trackName
        let color = colorByDay
        let share = shareInstead
        let keys = exportTripKeys
        let archive = exportsTripFiles
        let containers = includeContainers
        var names: [String: String] = [:]
        if kind == .places {
            for p in places { names[p.key] = labels.displayName(p) }
        }
        let filename = filenameFor(kind, format: format, keys: keys)
        let result: Result<(URL, ExportOutcome), Error> = await Task.detached(priority: .userInitiated) {
            do {
                let dir = try Self.exportDirectory()
                var url = dir.appendingPathComponent(filename)
                let outcome: ExportOutcome
                switch kind {
                case .track:
                    outcome = core.exportTrack(f, format: format, colorByDay: color, name: name, to: url)
                case .trips where archive:
                    // The archive says how many files it holds, and that is
                    // known once it is written: a trip the filters left
                    // without points has no GPX, KML or GeoJSON.
                    let part = dir.appendingPathComponent("trips.part")
                    outcome = core.exportTripFiles(f, keys: keys, format: format, to: part)
                    if !outcome.failed && outcome.count > 0 {
                        url = dir.appendingPathComponent(CoreTimeline.tripArchiveName(count: outcome.count, format: format))
                        try FileManager.default.moveItem(at: part, to: url)
                    }
                case .trips:
                    outcome = core.exportTrips(f, keys: keys, format: format, name: name, to: url)
                case .places:
                    outcome = core.exportPlaces(f, includeContainers: containers, names: names,
                                                format: format, name: name, to: url)
                }
                return .success((url, outcome))
            } catch {
                return .failure(error)
            }
        }.value

        guard generation == loadGeneration else {
            if case .success(let (url, _)) = result { try? FileManager.default.removeItem(at: url) }
            return
        }
        switch result {
        case .failure(let error):
            exportState = .failed(formatName: format.displayName, detail: Self.describe(error))
        case .success(let (url, outcome)):
            if outcome.failed {
                exportState = .failed(
                    formatName: format.displayName,
                    detail: [outcome.errorClass, outcome.message].compactMap { $0 }.joined(separator: ": ")
                )
            } else if outcome.count == 0 {
                exportState = .nothing(kind)
            } else {
                pendingExport = PendingExport(url: url, count: outcome.count, kind: kind, format: format, share: share)
            }
        }
    }

    /// The save dialog closed: [savedAs] is the name the user gave the file,
    /// nil when they cancelled; [folder] is where it went (see SavedLocation).
    func finishSave(savedAs: String?, folder: String? = nil) {
        guard let pending = pendingExport else { return }
        pendingExport = nil
        if pending.isStatistics {
            statisticsMessage = savedAs.map { StatisticsMessage(text: L.f("stats_saved", $0), failed: false) }
            try? FileManager.default.removeItem(at: pending.url)
            return
        }
        exportState = savedAs.map {
            .saved(kind: pending.kind, count: pending.count, fileName: $0, folder: folder)
        } ?? .idle
        try? FileManager.default.removeItem(at: pending.url)
    }

    /// The share sheet closed. Whether something received the file we never
    /// learn, so the message only says the file was prepared.
    func finishShare(completed: Bool) {
        guard let pending = pendingExport else { return }
        pendingExport = nil
        // The share sheet has said what it did; the file is ours to say nothing of.
        if pending.isStatistics { return }
        exportState = completed
            ? .shared(kind: pending.kind, count: pending.count, formatName: pending.format.displayName)
            : .idle
    }

    /// Android's names: Timeline[_dates][_hours].ext for the track,
    /// Timeline_trips / Timeline_places likewise, and ticked trips by their
    /// own dates or count.
    private func filenameFor(_ kind: ContentKind, format: ExportFormatChoice, keys: [Int64]) -> String {
        let track = CoreTimeline.suggestedFilename(filter, format: format)
        switch kind {
        case .track:
            return track
        case .places:
            return track.replacingOccurrences(of: "Timeline", with: "Timeline_places", options: .anchored)
        case .trips:
            let checked = visibleTrips.filter { keys.contains($0.key) }
            if checked.count == 1, let t = checked.first {
                return "Timeline_trip_\(Self.isoDay(t.startDay))_\(Self.isoDay(t.endDay)).\(format.fileExtension)"
            }
            if checked.count > 1 {
                return "Timeline_trips_\(checked.count).\(format.fileExtension)"
            }
            return track.replacingOccurrences(of: "Timeline", with: "Timeline_trips", options: .anchored)
        }
    }

    /// "2026-11-26": a Gregorian date whatever the device calendar, as on Android.
    nonisolated static func isoDay(_ d: Date, timeZone: TimeZone = .current) -> String {
        let c = Calendar.gregorian(in: timeZone).dateComponents([.year, .month, .day], from: d)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    /// One export pending at a time: the previous one is cleared out first,
    /// since a whole Timeline export can be tens of megabytes.
    nonisolated static func exportDirectory() throws -> URL {
        try freshTemporaryDirectory("Export")
    }

    /// [name] in the temporary directory, emptied of what an earlier export
    /// left there: iOS clears tmp only when it likes, and until then every
    /// file counts against the app's storage.
    nonisolated static func freshTemporaryDirectory(_ name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(name, isDirectory: true)
        if FileManager.default.fileExists(atPath: dir.path(percentEncoded: false)) {
            try FileManager.default.removeItem(at: dir)
        }
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    nonisolated static func describe(_ error: Error) -> String {
        let ns = error as NSError
        return "\(ns.domain) \(ns.code): \(ns.localizedDescription)"
    }
}
