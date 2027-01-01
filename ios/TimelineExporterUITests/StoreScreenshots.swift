import UIKit
import XCTest

/// The raw App Store screenshots, one fresh launch per scene and language. The
/// app puts itself in each state (ScreenshotMode); this only launches, waits
/// for the scene to settle and writes the screen as a PNG.
///
/// Driven by tools/ios/store_screenshots.sh through environment variables
/// (xcodebuild passes TEST_RUNNER_<NAME> to the runner as <NAME>):
///   SCREENSHOT_DIR       the raw root: <dir>/<locale>/<kind>/<name>.png (a
///                        host path: the simulator shares the Mac's file system)
///   SCREENSHOT_KIND      iphone, ipad or iphone-small, and for a layout check
///                        the folder's whole name: iphone-portrait, ipad-dark
///   SCREENSHOT_LOCALES   comma list of locale=language, e.g. en-US=en,zh-CN=zh-Hans
///   SCREENSHOT_SCENES    optional, a comma list of scenes to take
///   SCREENSHOT_ORIENTATION  optional, "landscape" to turn the device first
///   SCREENSHOT_RESUME    optional, "1": keep the PNGs already there and take
///                        only the missing ones (the script's rerun after a
///                        failed or interrupted run)
///
/// Every language runs in this one test: a test run per language cost about
/// a minute and a half of xcodebuild start-up each. Failures name the locale
/// as "[de-DE] 03_map_fullscreen: ...", which the script collects.
///
/// The names are the Android captures', so tools/store_shots frames both
/// platforms from one config.
final class StoreScreenshots: XCTestCase {
    /// Scene (ScreenshotMode.Scene) -> capture name.
    private static let scenes: [(scene: String, name: String)] = [
        ("map", "03_map_fullscreen"),
        ("mapimage", "13_map_image"),
        ("trip", "11_trip"),
        ("trips", "12_trips"),
        ("days", "10_days"),
        ("places", "08_places"),
        ("formats", "05_formats"),
        ("empty", "06_start_empty"),
        ("overview", "02_overview"),
    ]

    /// The iPad's two panes: layout checks, and the 16:9 picture the turned
    /// iPad's store set frames. Taken when named in SCREENSHOT_SCENES, and
    /// everywhere but in the iPhone's store set.
    private static let layoutScenes: [(scene: String, name: String)] = [
        ("tripPreview", "20_trip_previewed"),
        ("placeSelected", "21_place_selected"),
        ("mapimageLandscape", "22_map_image_16x9"),
        ("statistics", "23_statistics"),
        ("statisticsMonth", "24_statistics_month"),
        ("files", "25_files"),
    ]

    /// The map draws OpenFreeMap tiles off the network; the app reports
    /// "idle" once they are in (TimelineMapView), this is the most it waits.
    private static let mapIdleWait: TimeInterval = 20

    /// The device is turned to landscape: the iPad's store set, or a layout check.
    private var turned = false

    /// A turned iPad: the loaded page has its map in a pane beside the lists.
    private var expectsSplit = false

    /// A phone: the Trips and Places lists fill the screen, with no map; a
    /// picked trip or place is on a page of its own, which has one.
    private var listOnly = false

    /// What went wrong in the scene being taken. A scene that fails is taken
    /// once more from a fresh launch before it fails the run: one 11_trip that
    /// never opened its page, on a cold simulator, threw away an hour of shots.
    private var problems: [String] = []
    private static let attempts = 2

    override func setUp() {
        continueAfterFailure = true
    }

    @MainActor
    func testCaptureStoreScreenshots() throws {
        let env = ProcessInfo.processInfo.environment
        let root = try XCTUnwrap(env["SCREENSHOT_DIR"], "SCREENSHOT_DIR is not set")
        let kind = try XCTUnwrap(env["SCREENSHOT_KIND"], "SCREENSHOT_KIND is not set")
        let locales = try XCTUnwrap(env["SCREENSHOT_LOCALES"], "SCREENSHOT_LOCALES is not set")
            .split(separator: ",")
            .compactMap { pair -> (locale: String, language: String)? in
                let parts = pair.split(separator: "=", maxSplits: 1).map { $0.trimmingCharacters(in: .whitespaces) }
                return parts.count == 2 ? (parts[0], parts[1]) : nil
            }
        XCTAssertFalse(locales.isEmpty, "SCREENSHOT_LOCALES has no locale=language pair")
        let only = Self.list(env["SCREENSHOT_SCENES"])
        let resume = env["SCREENSHOT_RESUME"] == "1"
        turned = env["SCREENSHOT_ORIENTATION"] == "landscape"
        if turned {
            XCUIDevice.shared.orientation = .landscapeLeft
        }
        // By the start of the name: "iphone-portrait" compared whole was no
        // phone, and the run waited for a map that its lists do not have.
        expectsSplit = turned && kind.hasPrefix("ipad")
        listOnly = kind.hasPrefix("iphone")
        let scenes = only != nil || kind != "iphone" ? Self.scenes + Self.layoutScenes : Self.scenes

        for (locale, language) in locales {
            let dir = "\(root)/\(locale)/\(kind)"
            try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            for (scene, name) in scenes where only?.contains(scene) ?? true {
                // Only good shots are written to the set, so one that is there is done.
                if resume, FileManager.default.fileExists(atPath: "\(dir)/\(name).png") { continue }
                for attempt in 1...Self.attempts {
                    problems = []
                    XCTContext.runActivity(named: "\(locale) \(name) #\(attempt)") { _ in
                        capture(scene: scene, name: name, locale: locale, language: language, dir: dir,
                                failedDir: "\(root)/_failed")
                    }
                    if problems.isEmpty { break }
                    if attempt < Self.attempts {
                        print("[\(locale)] \(name): \(problems.joined(separator: "; ")); trying again")
                    } else {
                        problems.forEach { XCTFail($0) }
                    }
                }
            }
        }
    }

    @MainActor
    private func capture(scene: String, name: String, locale: String, language: String, dir: String,
                         failedDir: String) {
        let tag = "[\(locale)] \(name)"
        let app = XCUIApplication()
        app.launchArguments = [
            "-screenshotScene", scene,
            "-AppleLanguages", "(\(language))",
            "-AppleLocale", Self.locale(language),
        ]
        if scene == "mapimageLandscape" {
            // In the argument domain: for this launch only, the setting stays.
            app.launchArguments += ["-map_image_aspect", "landscape"]
        }
        app.launch()
        defer { app.terminate() }

        var ok = true
        switch scene {
        case "empty":
            // The welcome text fills the first screen; the toolbar is always there.
            ok = app.buttons["moreMenu"].waitForExistence(timeout: 20)
            if !ok { problems.append("\(tag): no start screen") }
            sleep(1)
        case "overview":
            // The loaded file on its Track: the header, the map, the Export bar.
            ok = app.descendants(matching: .any)["files"].waitForExistence(timeout: 30)
            if !ok { problems.append("\(tag): the file never loaded") }
            sleep(3)
            if ok, app.descendants(matching: .any)["map"].exists {
                _ = waitForIdleMap(app, fullScreen: false)
                sleep(1)
            }
        case "formats":
            // The app opens the Export sheet itself (ScreenshotMode.opensExport).
            ok = app.buttons["exportRun"].waitForExistence(timeout: 30)
            if !ok { problems.append("\(tag): the Export sheet never opened") }
            sleep(2)
        case "statistics", "statisticsMonth", "files":
            // The app opens the sheet itself.
            ok = app.buttons[scene == "files" ? "filesClose" : "statisticsClose"].waitForExistence(timeout: 30)
            if !ok { problems.append("\(tag): the sheet never opened") }
            sleep(2)
        case "trips" where listOnly, "places" where listOnly:
            ok = app.descendants(matching: .any)["modeTitle"].waitForExistence(timeout: 30)
            if !ok { problems.append("\(tag): the list never appeared") }
            sleep(2)
        case "mapimage", "mapimageLandscape":
            // The row is in the Export sheet, which the app opens itself.
            ok = tap(app, "mapImage", tag: tag)
            if ok {
                // Any element type: with its overlay the picture is not always an "image".
                ok = app.descendants(matching: .any)["mapImagePreview"].waitForExistence(timeout: 60)
                if !ok { problems.append("\(tag): the preview never rendered") }
                sleep(1)
            }
        default:
            let map = app.descendants(matching: .any)["map"]
            ok = map.waitForExistence(timeout: 30)
            if !ok { problems.append("\(tag): the map never appeared") }
            let fullScreen = scene == "map" || scene == "days"
            if ok, !fullScreen, expectsSplit {
                // By area, which a turn cannot swap: the pane is about 60% of
                // the screen, the map in the page about a quarter.
                let screen = app.windows.firstMatch.frame
                let share = (map.frame.width * map.frame.height) / max(1, screen.width * screen.height)
                if share <= 0.4 {
                    problems.append("\(tag): the map is in the page, not beside it (\(map.frame) in \(screen))")
                }
            }
            if ok, fullScreen {
                ok = tap(app, "mapExpand", tag: tag)
            }
            if ok {
                if !waitForIdleMap(app, fullScreen: fullScreen) {
                    print("\(tag): the map did not report idle in \(Int(Self.mapIdleWait)) s, taking it anyway")
                }
                sleep(1)
            }
        }

        let shot = XCUIScreen.main.screenshot()
        if !ok || !problems.isEmpty {
            let attachment = XCTAttachment(screenshot: shot)
            attachment.name = "\(locale)-\(name)-failed"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        // A failed shot is kept apart, not in the set: a resumed run takes
        // again whatever is missing there.
        let failed = !ok || !problems.isEmpty
        let url = failed
            ? URL(fileURLWithPath: failedDir).appendingPathComponent("\(locale)-\(name).png")
            : URL(fileURLWithPath: dir).appendingPathComponent("\(name).png")
        do {
            if failed {
                try FileManager.default.createDirectory(atPath: failedDir, withIntermediateDirectories: true)
            }
            try Self.upright(shot.pngRepresentation, turned: turned).write(to: url)
        } catch {
            problems.append("\(tag): could not write \(url.path): \(error)")
        }
    }

    /// Taps a button once it is there and enabled and the scene has had a
    /// moment to settle.
    @MainActor
    private func tap(_ app: XCUIApplication, _ id: String, tag: String) -> Bool {
        let button = app.buttons[id]
        guard button.waitForExistence(timeout: 30) else {
            problems.append("\(tag): the button \(id) never appeared")
            return false
        }
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "isEnabled == true AND isHittable == true"),
                                                object: button)
        guard XCTWaiter().wait(for: [enabled], timeout: 20) == .completed else {
            problems.append("\(tag): the button \(id) never became tappable")
            return false
        }
        sleep(2)
        button.tap()
        return true
    }

    /// Polls for a map whose value is "idle"; in the full-screen scenes it
    /// has to be the big one: the map in the list goes idle first, and the
    /// pane beside a wide page is as tall as the screen but not as wide.
    @MainActor
    private func waitForIdleMap(_ app: XCUIApplication, fullScreen: Bool) -> Bool {
        let deadline = Date().addingTimeInterval(Self.mapIdleWait)
        let screen = app.windows.firstMatch.frame
        let maps = app.descendants(matching: .any).matching(identifier: "map")
        while Date() < deadline {
            for map in maps.allElementsBoundByIndex where map.exists {
                let big = map.frame.height > screen.height * 0.7 && map.frame.width > screen.width * 0.9
                if map.value as? String == "idle", !fullScreen || big {
                    return true
                }
            }
            Thread.sleep(forTimeInterval: 0.5)
        }
        return false
    }

    /// XCUIScreen hands back the panel as it is built, portrait, however the
    /// device is turned: a landscapeLeft capture came out on its side, the top
    /// of the app along the right edge. Turned a quarter anticlockwise here,
    /// so the PNG is the screen as it is seen.
    static func upright(_ png: Data, turned: Bool) -> Data {
        guard turned, let cg = UIImage(data: png)?.cgImage, cg.height > cg.width else { return png }
        let w = CGFloat(cg.width), h = CGFloat(cg.height)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: h, height: w), format: format)
        return renderer.pngData { context in
            // (x, y) -> (y, w - x): the right edge becomes the top.
            context.cgContext.translateBy(x: 0, y: w)
            context.cgContext.rotate(by: -.pi / 2)
            UIImage(cgImage: cg).draw(in: CGRect(x: 0, y: 0, width: w, height: h))
        }
    }

    private static func list(_ value: String?) -> Set<String>? {
        guard let value else { return nil }
        let items = Set(value.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty })
        return items.isEmpty ? nil : items
    }

    /// A region for the language, so numbers and dates read the way they do there.
    private static func locale(_ language: String) -> String {
        switch language {
        case "en": "en_US"
        case "ar": "ar_SA"
        case "pt-BR": "pt_BR"
        case "zh-Hans": "zh_CN"
        case "zh-Hant": "zh_TW"
        case "uk": "uk_UA"
        case "ja": "ja_JP"
        case "ko": "ko_KR"
        case "sv": "sv_SE"
        case "hi": "hi_IN"
        default: "\(language)_\(language.uppercased())"
        }
    }
}
