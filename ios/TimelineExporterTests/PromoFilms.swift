import XCTest
@testable import TimelineExporter

/// The Norway holiday's trip video, written by the app's own recorder for the
/// App Store preview (tools/ios/promo_takes.sh), 900 wide: the clip shows it at
/// 886 at most, and a simulator is slow with every pixel. Without the
/// app's page: a simulator draws OpenGL and encodes on the Mac's processor,
/// and a page that plays the video at the same time slows both down.
///
/// Driven through environment variables (TEST_RUNNER_<NAME>):
///   PROMO_DIR     a host folder: film-<style>.mp4, and progress.txt with a
///                 line whenever there is something to tell
///   PROMO_LOOK    night, poster or passport
///   PROMO_FRAMES  how many frames from the start; the clip needs no more
///
/// Not a check: skipped without PROMO_DIR.
final class PromoFilms: XCTestCase {
    func testFilm() async throws {
        let environment = ProcessInfo.processInfo.environment
        guard let path = environment["PROMO_DIR"], !path.isEmpty else { throw XCTSkip("PROMO_DIR is not set") }
        let look = try XCTUnwrap(FilmLook(rawValue: environment["PROMO_LOOK"] ?? ""), "PROMO_LOOK is not a style")
        let frames = try XCTUnwrap(Int(environment["PROMO_FRAMES"] ?? ""), "PROMO_FRAMES is not a number")
        let dir = URL(fileURLWithPath: path, isDirectory: true)
        let progress = Progress(dir.appendingPathComponent("progress.txt"))

        let film = try await norway(look)
        progress.add("\(look.rawValue): planned, \(film.seconds) s long, recording \(frames) frames")
        let url = dir.appendingPathComponent("film-\(look.rawValue).mp4")
        // The simulator's encoder stalls now and then ("does not keep up").
        for attempt in 1...3 {
            let start = Date()
            var told = 0
            let outcome = await record(film, to: url, frames: frames) { part in
                let done = Int(part * Double(frames))
                if done >= told + 30 {
                    told = done
                    progress.add("\(look.rawValue): \(done) of \(frames) frames in \(Int(Date().timeIntervalSince(start))) s")
                }
                return true
            }
            if outcome == .whole {
                progress.add("\(look.rawValue): done in \(Int(Date().timeIntervalSince(start))) s")
                return
            }
            progress.add("\(look.rawValue): try \(attempt) ended with \(outcome)")
        }
        XCTFail("\(look.rawValue): no try gave a whole film")
    }

    /// The trip ScreenshotMode picks too, planned as its page does.
    private func norway(_ look: FilmLook) async throws -> CoreFilm {
        let demo = try XCTUnwrap(Bundle.main.url(forResource: "timeline_demo", withExtension: "json"))
        guard case .opened(let core) = CoreTimeline.open(url: demo, progress: { _ in }) else {
            throw Failure(message: "the demo file did not open")
        }
        let calendar = Calendar.gregorian()
        let day = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 5, day: 12)))
        let trip = try XCTUnwrap(core.tripList().trips.first { calendar.isDate($0.startDay, inSameDayAs: day) },
                                 "no Norway holiday in the demo")
        switch await FilmStudioCore().plan(core, keys: [trip.key], allYears: false, hideHome: true, look: look) {
        case .ready(let film): return film
        case .nothing: throw Failure(message: "nothing to show")
        case .failed(let message): throw Failure(message: message)
        }
    }

    /// Away from Swift concurrency's threads, as the app records.
    private func record(_ film: CoreFilm, to url: URL, frames: Int, step: @escaping (Double) -> Bool) async -> FilmOutcome {
        await withCheckedContinuation { done in
            DispatchQueue(label: "promo film").async {
                done.resume(returning: film.record(to: url, width: 900, frames: frames, step: step))
            }
        }
    }

    private struct Failure: Error { let message: String }

    /// Read by the script while the test runs.
    private final class Progress: @unchecked Sendable {
        private let url: URL
        private var text = ""

        init(_ url: URL) { self.url = url }

        func add(_ line: String) {
            text += line + "\n"
            try? text.write(to: url, atomically: true, encoding: .utf8)
        }
    }
}
