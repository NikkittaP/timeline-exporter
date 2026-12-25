import XCTest

/// The trip video's page on a device that is turned: beside the settings on
/// its side, over them upright, and a recording that goes on through the turn.
/// Not a store shot. Run by hand or by CI with -only-testing; with
/// SCREENSHOT_DIR set (see StoreScreenshots) every state is also written there.
final class FilmTurn: XCTestCase {
    /// A simulator draws and encodes on the Mac's processor: slower than a phone.
    private static let recordingWait: TimeInterval = 600

    @MainActor
    func testThePageTurnsAndTheRecordingGoesOn() throws {
        let device = XCUIDevice.shared
        device.orientation = .portrait
        defer { device.orientation = .portrait }
        let app = XCUIApplication()
        app.launchArguments = ["-screenshotScene", "trips", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }

        let entry = app.buttons["filmOfYear"].firstMatch
        XCTAssertTrue(entry.waitForExistence(timeout: 60), "no way into the video from the list of trips")
        entry.tap()
        let preview = app.buttons["filmPreview"]
        XCTAssertTrue(preview.waitForExistence(timeout: 90), "the preview never played")
        sleep(4)
        try shoot("film-1-upright", turned: false)
        check(app, beside: false)

        device.orientation = .landscapeLeft
        sleep(3)
        XCTAssertTrue(preview.waitForExistence(timeout: 60), "the preview is gone after the turn")
        sleep(4)
        try shoot("film-2-turned", turned: true)
        check(app, beside: true)
        for side in [UIDeviceOrientation.portrait, .landscapeLeft] {
            device.orientation = side
            sleep(3)
            XCTAssertTrue(preview.waitForExistence(timeout: 60), "the preview is gone after another turn")
        }

        app.buttons["filmMake"].tap()
        let cancel = app.buttons["filmCancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 20), "the recording did not start")
        try shoot("film-3-recording-turned", turned: true)
        device.orientation = .portrait
        sleep(3)
        let save = app.buttons["filmSave"]
        XCTAssertTrue(cancel.exists || save.exists, "the turn stopped the recording")
        try shoot("film-4-recording-upright", turned: false)

        device.orientation = .landscapeLeft
        XCTAssertTrue(save.waitForExistence(timeout: Self.recordingWait), "the recording did not end")
        sleep(2)
        try shoot("film-5-done-turned", turned: true)
        XCTAssertTrue(save.isHittable && app.buttons["filmShare"].isHittable, "Save and Share do not fit the turned page")
        device.orientation = .portrait
        sleep(3)
        XCTAssertTrue(save.exists, "the turn threw the finished video away")
        try shoot("film-6-done-upright", turned: false)
    }

    /// The picture is whole, on the side it belongs to, and the button is in reach.
    @MainActor
    private func check(_ app: XCUIApplication, beside: Bool) {
        let window = app.windows.firstMatch.frame
        let picture = app.buttons["filmPreview"].frame
        let make = app.buttons["filmMake"]
        XCTAssertTrue(make.isHittable, "the button is out of reach in \(window)")
        XCTAssertTrue(window.insetBy(dx: -1, dy: -1).contains(picture), "the picture \(picture) is cut by \(window)")
        XCTAssertGreaterThan(picture.height, window.height * (beside ? 0.5 : 0.3), "the picture is a stamp in \(window)")
        if UIDevice.current.userInterfaceIdiom == .pad {
            let hideHome = app.switches["filmHideHome"].firstMatch.frame
            XCTAssertLessThanOrEqual(hideHome.maxY, make.frame.minY, "the settings have to be scrolled in \(window)")
        }
        if beside {
            XCTAssertLessThanOrEqual(picture.maxX, make.frame.minX, "the picture is not beside the settings in \(window)")
        }
    }

    @MainActor
    private func shoot(_ name: String, turned: Bool) throws {
        let shot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        guard let dir = ProcessInfo.processInfo.environment["SCREENSHOT_DIR"], !dir.isEmpty else { return }
        try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try StoreScreenshots.upright(shot.pngRepresentation, turned: turned)
            .write(to: URL(fileURLWithPath: dir).appendingPathComponent(name + ".png"))
    }
}
