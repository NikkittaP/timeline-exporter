import AVFoundation
import XCTest
@testable import TimelineExporter

/// The trip video as this phone draws and writes it: OpenGL, letters, the
/// bundled map and the encoder. What the film shows is decided in the shared
/// module, whose own tests cover it.
final class FilmTests: XCTestCase {
    private func timeline() throws -> CoreTimeline {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "timeline_demo", withExtension: "json"))
        guard case .opened(let core) = CoreTimeline.open(url: url, progress: { _ in }) else {
            throw XCTSkip("the demo file did not open")
        }
        return core
    }

    private func film(_ look: FilmLook, trips: Int = .max, framing: FilmFraming = .full) async throws -> CoreFilm {
        let core = try timeline()
        let keys = core.tripList().trips.map(\.key).suffix(trips)
        XCTAssertFalse(keys.isEmpty)
        switch await FilmStudioCore().plan(core, keys: Array(keys), allYears: trips != 1, hideHome: true, look: look, framing: framing) {
        case .ready(let film): return film
        case .nothing: throw Failure(message: "nothing to show")
        case .failed(let message): throw Failure(message: message)
        }
    }

    private struct Failure: Error { let message: String }

    /// Without them the video is drawn in the system's font, and nothing says so.
    func testTheFilmsRobotoIsInTheApp() throws {
        let folder = try XCTUnwrap(Bundle.main.url(forResource: "FilmFonts", withExtension: nil))
        for face in ["thin", "plain", "heavy", "bold"] {
            let file = folder.appendingPathComponent("roboto-\(face).ttf")
            XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "no \(file.lastPathComponent)")
        }
    }

    /// Average brightness and its spread over a coarse copy of a picture.
    private func light(_ image: UIImage) throws -> (mean: Double, spread: Double) {
        let side = 32
        var bytes = [UInt8](repeating: 0, count: side * side)
        let context = try XCTUnwrap(CGContext(data: &bytes, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side,
                                              space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue))
        context.draw(try XCTUnwrap(image.cgImage), in: CGRect(x: 0, y: 0, width: side, height: side))
        let values = bytes.map(Double.init)
        let mean = values.reduce(0, +) / Double(values.count)
        return (mean, (values.map { ($0 - mean) * ($0 - mean) }.reduce(0, +) / Double(values.count)).squareRoot())
    }

    func testEveryStyleDrawsEveryPartOfTheFilm() async throws {
        for look in FilmLook.allCases {
            let film = try await film(look)
            XCTAssertGreaterThan(film.seconds, 10)
            let times = [2.4, film.poster, film.seconds * 0.55, film.seconds - 1.5]
            let pictures = try film.stills(side: 360, at: times)
            XCTAssertEqual(pictures.count, times.count)
            for (time, picture) in zip(times, pictures) {
                XCTAssertEqual(picture.cgImage?.width, 360)
                XCTAssertEqual(picture.cgImage?.height, 640)
                let light = try light(picture)
                XCTAssertGreaterThan(light.spread, 4, "\(look) at \(time) s is one flat colour")
                try keep(picture, name: "film-\(look)-\(Int(time * 10))")
            }
        }
    }

    /// The words stand elsewhere, over a map that still fills the picture.
    func testASocialVideoIsAnotherPicture() async throws {
        for look in FilmLook.allCases {
            let full = try await film(look)
            let social = try await film(look, framing: .social)
            XCTAssertEqual(social.seconds, full.seconds)
            let times = [1.6, full.poster, full.seconds * 0.55, full.seconds - 1.5]
            let pairs = zip(times, zip(try full.stills(side: 360, at: times), try social.stills(side: 360, at: times)))
            for (time, (a, b)) in pairs {
                XCTAssertGreaterThan(try distance(XCTUnwrap(a.cgImage), XCTUnwrap(b.cgImage)), 1, "\(look) at \(time) s")
                try keep(b, name: "film-social-\(look)-\(Int(time * 10))")
            }
        }
    }

    func testAWideVideoIsWide() async throws {
        for look in FilmLook.allCases {
            let full = try await film(look)
            let wide = try await film(look, framing: .wide)
            XCTAssertEqual(wide.seconds, full.seconds)
            XCTAssertEqual(wide.framing.ratio, 16 / 9, accuracy: 0.001)
            let times = [1.6, wide.poster, wide.seconds * 0.55, wide.seconds - 1.5]
            for (time, picture) in zip(times, try wide.stills(side: 360, at: times)) {
                XCTAssertEqual(picture.cgImage?.width, 640)
                XCTAssertEqual(picture.cgImage?.height, 360)
                XCTAssertGreaterThan(try light(picture).spread, 4, "\(look) at \(time) s is one flat colour")
                try keep(picture, name: "film-wide-\(look)-\(Int(time * 10))")
            }
        }
    }

    /// One picture in the full size: what the graphics chip has to hold.
    func testDrawsIn4K() async throws {
        let film = try await film(.poster, trips: 1, framing: .wide)
        let picture = try XCTUnwrap(film.stills(side: FilmSide.uhd, at: [film.poster]).first)
        XCTAssertEqual(picture.cgImage?.width, 3840)
        XCTAssertEqual(picture.cgImage?.height, 2160)
        XCTAssertGreaterThan(try light(picture).spread, 4)
        XCTAssertEqual(Double(film.bytes(side: FilmSide.uhd)) / Double(film.bytes(side: FilmSide.hd)), 4, accuracy: 0.01)
    }

    func test4KNeedsMemory() {
        XCTAssertFalse(BigFilm.enough(memory: 3_100_000_000))
        XCTAssertTrue(BigFilm.enough(memory: 3_700_000_000))
    }

    func testTheGuidesAreWhereTheWordsStop() {
        let zone = FilmFraming.zone
        XCTAssertEqual(zone.minX * 1080, 64, accuracy: 0.01)
        XCTAssertEqual(zone.minY * 1920, 200, accuracy: 0.01)
        XCTAssertEqual(zone.maxX * 1080, 930, accuracy: 0.01)
        XCTAssertEqual(zone.maxY * 1920, 1380, accuracy: 0.01)
    }

    /// Attached to the test result, and for CI also written to a folder.
    private func keep(_ picture: UIImage, name: String) throws {
        let data = try XCTUnwrap(picture.jpegData(compressionQuality: 0.6))
        let attachment = XCTAttachment(data: data, uniformTypeIdentifier: "public.jpeg")
        attachment.name = name + ".jpg"
        attachment.lifetime = .keepAlways
        add(attachment)
        guard let dir = ProcessInfo.processInfo.environment["MAP_IMAGE_SAMPLES"], !dir.isEmpty else { return }
        let folder = URL(fileURLWithPath: dir, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try data.write(to: folder.appendingPathComponent(name + ".jpg"))
    }

    private func file(_ name: String) -> URL { FileManager.default.temporaryDirectory.appendingPathComponent(name) }

    /// Away from Swift concurrency's threads, as the app records.
    private func record(_ film: CoreFilm, to url: URL, frames: Int, plain: Bool = false, step: @escaping (Double) -> Bool) async -> FilmOutcome {
        await withCheckedContinuation { done in
            DispatchQueue(label: "film test").async {
                var outcome = FilmOutcome.stopped
                // The simulator's encoder stalls now and then. That alone is tried again.
                for _ in 1...3 {
                    outcome = film.record(to: url, side: 360, frames: frames, plain: plain, step: step)
                    if outcome != .failed("The encoder does not keep up") { break }
                }
                done.resume(returning: outcome)
            }
        }
    }

    func testRecordsAnMp4() async throws { try await checkRecording(plain: false) }

    func testRecordsAWideMp4() async throws { try await checkRecording(plain: false, framing: .wide) }

    /// What a recording falls back to when the graphics chip cannot write to the encoder.
    func testRecordsTheSameWhenPicturesAreReadThePlainWay() async throws { try await checkRecording(plain: true) }

    private func checkRecording(plain: Bool, framing: FilmFraming = .full) async throws {
        let film = try await film(.night, trips: 1, framing: framing)
        let wide = framing == .wide
        let url = file("film-test.mp4")
        defer { try? FileManager.default.removeItem(at: url) }
        let outcome = await record(film, to: url, frames: 45, plain: plain) { _ in true }
        XCTAssertEqual(outcome, .whole)
        let asset = AVURLAsset(url: url)
        let duration = try await asset.load(.duration).seconds
        XCTAssertEqual(duration, 1.5, accuracy: 0.05)
        let tracks = try await asset.load(.tracks)
        XCTAssertEqual(tracks.count, 1)
        let size = try await tracks[0].load(.naturalSize)
        XCTAssertEqual(size, wide ? CGSize(width: 640, height: 360) : CGSize(width: 360, height: 640))
        let formats = try await tracks[0].load(.formatDescriptions)
        XCTAssertEqual(formats.first?.mediaSubType, .h264)

        // The right way up and in the right colours: the same moment, drawn and decoded.
        let generator = AVAssetImageGenerator(asset: asset)
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = .zero
        let decoded = try await generator.image(at: CMTime(value: 40, timescale: 30)).image
        let drawn = try XCTUnwrap(film.stills(side: 360, at: [40.0 / 30]).first?.cgImage)
        try keep(UIImage(cgImage: decoded), name: "film-decoded" + (plain ? "-plain" : "") + (wide ? "-wide" : ""))
        XCTAssertLessThan(try distance(decoded, drawn), 12)
    }

    /// Mean difference of two pictures per colour, 0 to 255.
    private func distance(_ a: CGImage, _ b: CGImage) throws -> Double {
        let (w, h) = (36, 64)
        func small(_ image: CGImage) throws -> [UInt8] {
            var bytes = [UInt8](repeating: 0, count: w * h * 4)
            let context = try XCTUnwrap(CGContext(data: &bytes, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                                  space: CGColorSpace(name: CGColorSpace.sRGB)!,
                                                  bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
            context.interpolationQuality = .high
            context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
            return bytes
        }
        let (x, y) = (try small(a), try small(b))
        return zip(x, y).map { abs(Double($0) - Double($1)) }.reduce(0, +) / Double(w * h * 3)
    }

    func testAStoppedRecordingLeavesNoFile() async throws {
        let film = try await film(.poster, trips: 1)
        let url = file("film-stopped.mp4")
        let outcome = await record(film, to: url, frames: 60) { $0 < 0.1 }
        XCTAssertEqual(outcome, .stopped)
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
    }

    func testARecordingThatCannotBeWrittenFails() async throws {
        let film = try await film(.passport, trips: 1)
        let url = file("no such folder/film.mp4")
        guard case .failed = await record(film, to: url, frames: 10, step: { _ in true }) else {
            return XCTFail("recorded into a folder that is not there")
        }
    }
}
