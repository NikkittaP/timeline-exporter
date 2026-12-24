import XCTest

/// Moving footage for the App Store preview (tools/promo_video): the app used
/// at a readable pace on one language, while tools/ios/promo_takes.sh records
/// the simulator's screen, and then the trip video itself, saved by the app in
/// each of its styles.
///
/// Driven through environment variables (TEST_RUNNER_<NAME>):
///   PROMO_DIR   a host folder, shared with the script. The test writes there
///               marks.txt      "<unix time> <name>", where each take is
///               stop           the screen recording can end
///               film-<style>   a video is saved and waits in the app's
///                              temporary folder; the script copies it and
///                              deletes the file, and the test goes on.
///
/// Not a store shot and not a check: skipped without PROMO_DIR. A take that
/// fails is reported and the others still go on.
final class PromoTakes: XCTestCase {
    private var dir = URL(fileURLWithPath: "/")
    private var marks = ""

    /// A simulator draws and encodes on the Mac's processor: slower than a phone.
    private static let filmWait: TimeInterval = 900

    @MainActor
    func testTakes() throws {
        guard let path = ProcessInfo.processInfo.environment["PROMO_DIR"], !path.isEmpty else {
            throw XCTSkip("PROMO_DIR is not set")
        }
        dir = URL(fileURLWithPath: path)
        continueAfterFailure = true

        start()
        trips()
        places()
        styles()
        formats()
        write("stop", "")
        films()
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
        // The row's button carries its texts; the same trip in another year does not start a row on screen.
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "May 12", "2026"))
            .firstMatch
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

    /// The trip video's page, one style after another.
    @MainActor
    private func styles() {
        guard let app = openFilm("styles") else { return }
        defer { app.terminate() }
        sleep(1)
        mark("style-night")
        sleep(4)
        for style in ["poster", "passport"] {
            let button = app.buttons["filmStyle-\(style)"]
            guard button.waitForExistence(timeout: 10) else { return XCTFail("styles: no \(style)") }
            mark("style-\(style)-tap")
            button.tap()
            sleep(1)
            XCTAssertTrue(app.buttons["filmPreview"].waitForExistence(timeout: 90), "styles: \(style) never played")
            mark("style-\(style)")
            sleep(5)
        }
        mark("style-end")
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

    /// The same trip saved by the app in each style.
    @MainActor
    private func films() {
        for style in ["night", "poster", "passport"] {
            guard let app = openFilm("film \(style)") else { continue }
            defer { app.terminate() }
            let button = app.buttons["filmStyle-\(style)"]
            guard button.waitForExistence(timeout: 10) else {
                XCTFail("film \(style): no style button")
                continue
            }
            button.tap()
            sleep(2)
            guard app.buttons["filmPreview"].waitForExistence(timeout: 90) else {
                XCTFail("film \(style): never played")
                continue
            }
            app.buttons["filmMake"].tap()
            guard app.buttons["filmSave"].waitForExistence(timeout: Self.filmWait) else {
                XCTFail("film \(style): the recording did not end")
                continue
            }
            // The app clears its temporary folder for the next video, so it waits for the copy.
            let flag = dir.appendingPathComponent("film-\(style)")
            write(flag.lastPathComponent, "")
            let deadline = Date().addingTimeInterval(60)
            while FileManager.default.fileExists(atPath: flag.path), Date() < deadline { sleep(1) }
            XCTAssertFalse(FileManager.default.fileExists(atPath: flag.path), "film \(style): the script did not copy it")
        }
    }

    // MARK: - Steps

    @MainActor
    private func launch(_ scene: String) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-screenshotScene", scene, "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        return app
    }

    /// The Norway holiday's own page, and the trip video from it.
    @MainActor
    private func openFilm(_ take: String) -> XCUIApplication? {
        let app = launch("trip")
        let entry = app.buttons["filmOfTrip"]
        guard entry.waitForExistence(timeout: 60) else {
            XCTFail("\(take): no way into the video from the trip")
            app.terminate()
            return nil
        }
        sleep(1)
        entry.tap()
        guard app.buttons["filmPreview"].waitForExistence(timeout: 90) else {
            XCTFail("\(take): the preview never played")
            app.terminate()
            return nil
        }
        return app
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
