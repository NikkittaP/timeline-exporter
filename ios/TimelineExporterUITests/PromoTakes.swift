import XCTest

/// Moving footage for the App Store preview (tools/promo_video): the app used
/// at a readable pace, in English, while tools/ios/promo_takes.sh records the
/// simulator's screen. The trip video is not played here - a simulator is too
/// slow for it; TimelineExporterTests/PromoFilms writes it to files.
///
/// Driven through an environment variable (TEST_RUNNER_<NAME>):
///   PROMO_DIR   a host folder, shared with the script. The test writes there
///               marks.txt, "<unix time> <name>": where each take is.
///   PROMO_LOOK  "ipad" for the takes on an iPad on its side, where the map is
///               beside the lists; anything else is a phone, upright.
///
/// Not a store shot and not a check: skipped without PROMO_DIR. A take that
/// fails is reported and the others still go on.
final class PromoTakes: XCTestCase {
    private var dir = URL(fileURLWithPath: "/")
    private var marks = ""

    @MainActor
    func testTakes() throws {
        guard let path = ProcessInfo.processInfo.environment["PROMO_DIR"], !path.isEmpty else {
            throw XCTSkip("PROMO_DIR is not set")
        }
        dir = URL(fileURLWithPath: path)
        continueAfterFailure = true

        if ProcessInfo.processInfo.environment["PROMO_LOOK"] == "ipad" {
            XCUIDevice.shared.orientation = .landscapeLeft
            start()
            overview()
            tripsBesideMap()
            placesBesideMap()
            formats()
        } else {
            start()
            trips()
            places()
            formats()
        }
    }

    // MARK: - Takes

    /// The start screen, then the sample opens: the file, read, becomes a map.
    @MainActor
    private func start() {
        let app = launch("empty")
        defer { app.terminate() }
        let sample = app.buttons["trySample"]
        guard sample.waitForExistence(timeout: 30) else { return XCTFail("start: no sample button") }
        sleep(2)
        mark("start")
        sleep(2)
        mark("start-tap")
        sample.tap()
        XCTAssertTrue(app.descendants(matching: .any)["map"].waitForExistence(timeout: 60), "start: no map")
        mark("start-map")
        sleep(8)
        mark("start-end")
    }

    /// iPad: the whole track, framed on Europe.
    @MainActor
    private func overview() {
        let app = launch("overview")
        defer { app.terminate() }
        idleMap(app)
        mark("overview")
        sleep(4)
        mark("overview-end")
    }

    /// iPad: the Norway holiday picked in the list, and the map goes there.
    /// Not from the overview scene, which holds the map on Europe.
    @MainActor
    private func tripsBesideMap() {
        let app = launch("trips")
        defer { app.terminate() }
        let row = norwayRow(app)
        guard row.waitForExistence(timeout: 60) else { return XCTFail("trips: no Norway row") }
        idleMap(app)
        mark("trips")
        sleep(3)
        mark("trips-tap")
        row.tap()
        // The map says "idle" of the old picture until the new one is begun.
        sleep(1)
        idleMap(app)
        sleep(4)
        mark("trips-end")
    }

    /// iPad: the list of places beside their dots.
    @MainActor
    private func placesBesideMap() {
        let app = launch("places")
        defer { app.terminate() }
        guard app.descendants(matching: .any)["modeTitle"].waitForExistence(timeout: 60) else {
            return XCTFail("places: no list")
        }
        idleMap(app)
        mark("places")
        sleep(4)
        mark("places-end")
    }

    /// The list of trips, and the Norway holiday opened on its map.
    @MainActor
    private func trips() {
        let app = launch("overview")
        defer { app.terminate() }
        idleMap(app)
        let tab = app.buttons["Trips"].firstMatch
        guard tab.waitForExistence(timeout: 30) else { return XCTFail("trips: no Trips tab") }
        mark("trips")
        sleep(2)
        tab.tap()
        let row = norwayRow(app)
        guard row.waitForExistence(timeout: 30) else { return XCTFail("trips: no Norway row") }
        sleep(2)
        mark("trips-tap")
        row.tap()
        idleMap(app)
        sleep(3)
        mark("trips-end")
    }

    /// The list of places, then their dots on the map.
    @MainActor
    private func places() {
        let app = launch("places")
        defer { app.terminate() }
        guard app.descendants(matching: .any)["modeTitle"].waitForExistence(timeout: 60) else {
            return XCTFail("places: no list")
        }
        sleep(2)
        mark("places")
        sleep(2)
        let map = app.buttons["placesOnMap"]
        guard map.waitForExistence(timeout: 10) else { return XCTFail("places: no map button") }
        mark("places-tap")
        map.tap()
        idleMap(app)
        sleep(3)
        mark("places-end")
    }

    /// The export sheet, the four formats picked in turn.
    @MainActor
    private func formats() {
        let app = launch("formats")
        defer { app.terminate() }
        guard app.buttons["exportRun"].waitForExistence(timeout: 60) else { return XCTFail("formats: no sheet") }
        sleep(3)
        mark("formats")
        sleep(1)
        for format in ["KML", "GeoJSON", "CSV", "GPX"] {
            let segment = app.buttons[format].firstMatch
            guard segment.waitForExistence(timeout: 10) else {
                XCTFail("formats: no \(format)")
                continue
            }
            mark("formats-\(format)")
            segment.tap()
            Thread.sleep(forTimeInterval: 0.6)
        }
        sleep(2)
        mark("formats-end")
    }

    // MARK: - Steps

    @MainActor
    private func launch(_ scene: String) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-screenshotScene", scene, "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        return app
    }

    /// The row's button carries its texts; the same trip in another year does not start a row on screen.
    @MainActor
    private func norwayRow(_ app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "May 12", "2026")).firstMatch
    }

    /// The map reports "idle" once its tiles are in; a slow one is taken anyway.
    @MainActor
    private func idleMap(_ app: XCUIApplication) {
        let map = app.descendants(matching: .any).matching(identifier: "map").firstMatch
        guard map.waitForExistence(timeout: 30) else { return }
        let idle = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == 'idle'"), object: map)
        _ = XCTWaiter().wait(for: [idle], timeout: 20)
    }

    private func mark(_ name: String) {
        marks += String(format: "%.3f %@\n", Date().timeIntervalSince1970, name)
        write("marks.txt", marks)
    }

    private func write(_ name: String, _ text: String) {
        do {
            try text.write(to: dir.appendingPathComponent(name), atomically: true, encoding: .utf8)
        } catch {
            XCTFail("could not write \(name): \(error)")
        }
    }
}
