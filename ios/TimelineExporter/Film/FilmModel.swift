import Foundation
import Observation
import Photos
import UIKit

/// The trip video screen's work: planning the video on show, recording it,
/// saving it to Photos.
@MainActor
@Observable
final class FilmModel {
    enum Preview {
        case preparing
        /// [Int] tells one plan from the next.
        case ready(CoreFilm, Int)
        case nothing
        case failed
    }

    enum Output: Equatable {
        case none
        case recording(Double)
        case done(URL, Saving)
        /// So many bytes are needed.
        case noSpace(Int64)
        /// Why, in the words of the system, for a report.
        case failed(String)
    }

    enum Saving: Equatable {
        case not, working, saved, denied, failed
    }

    private(set) var preview = Preview.preparing
    private(set) var output = Output.none
    /// The finished video was asked for in 4K, which this device could not do.
    private(set) var reduced = false
    /// Whether to offer 4K.
    private(set) var offersBig = BigFilm.offered
    /// What the preview showed last, to look at while the recording has the
    /// graphics chip to itself.
    private(set) var picture: UIImage?
    /// The preview on screen, while there is one.
    @ObservationIgnored weak var player: CoreFilmPlayer?

    @ObservationIgnored private let studio = FilmStudioCore()
    @ObservationIgnored private var plans = 0
    @ObservationIgnored private var recording: Recording?

    var busy: Bool { if case .recording = output { true } else { false } }

    var film: CoreFilm? { if case .ready(let film, _) = preview { film } else { nil } }

    /// The recording under way, told to stop from the main thread and asked
    /// from its own.
    private final class Recording: @unchecked Sendable {
        private let lock = NSLock()
        private var stopped = false
        var goesOn: Bool { lock.withLock { !stopped } }
        func stop() { lock.withLock { stopped = true } }
    }

    /// Plans the video for these choices. A video already made was of others.
    func show(_ timeline: CoreTimeline, choice: FilmChoice, hideHome: Bool, look: FilmLook, framing: FilmFraming) async {
        cancel()
        output = .none
        plans += 1
        let plan = plans
        // The old picture stays for a moment: another style is planned at once.
        let slow = Task {
            try await Task.sleep(for: .milliseconds(250))
            if plan == plans { preview = .preparing }
        }
        let planned = await studio.plan(timeline, keys: choice.trips.map(\.key), allYears: choice.subject == .all,
                                        hideHome: hideHome, look: look, framing: framing)
        slow.cancel()
        guard plan == plans else { return }
        switch planned {
        case .ready(let film): preview = .ready(film, plan)
        case .nothing: preview = .nothing
        case .failed: preview = .failed
        }
    }

    /// Drops the finished video: it was of another size.
    func forget() {
        guard !busy else { return }
        output = .none
    }

    /// Room for the phone to go on living besides the video.
    private nonisolated static let spareBytes: Int64 = 50_000_000

    /// Nil when the system does not say.
    private nonisolated static func free(for url: URL) -> Int64? {
        let folder = url.deletingLastPathComponent()
        let free = try? folder.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
            .volumeAvailableCapacityForImportantUsage
        return free.flatMap { $0 > 0 ? $0 : nil }
    }

    /// Records the video, in 4K if [big]. Where that fails it is made again
    /// in 1080p without asking.
    func record(_ name: String, big: Bool) {
        guard !busy, let film else { return }
        picture = nil
        reduced = false
        let url: URL
        do {
            url = try TimelineStore.freshTemporaryDirectory("Film").appendingPathComponent(name)
        } catch {
            output = .failed(TimelineStore.describe(error))
            return
        }
        let side = big ? FilmSide.uhd : FilmSide.hd
        let need = film.bytes(side: side) + Self.spareBytes
        if let free = Self.free(for: url), free < need {
            output = .noSpace(need)
            return
        }
        let recording = Recording()
        self.recording = recording
        // Taken before the preview leaves the screen; it arrives when drawn.
        player?.freeze { [weak self] in self?.picture = $0 }
        output = .recording(0)
        DispatchQueue(label: "film recorder", qos: .userInitiated).async {
            var shown = 0
            func make(_ side: Int) -> FilmOutcome {
                film.record(to: url, side: side) { part in
                    let percent = Int(part * 100)
                    if percent != shown {
                        shown = percent
                        Task { @MainActor in self.progress(part, of: recording) }
                    }
                    return recording.goesOn
                }
            }
            var outcome = make(side)
            if case .failed(let message) = outcome {
                if let free = Self.free(for: url), free < Self.spareBytes {
                    Task { @MainActor in self.ranOut(need, of: recording) }
                    return
                }
                if big {
                    NSLog("The trip video in 4K failed: %@", message)
                    Task { @MainActor in self.bigFailed(of: recording) }
                    outcome = make(FilmSide.hd)
                }
            }
            let ended = outcome
            Task { @MainActor in self.finish(ended, url: url, of: recording) }
        }
    }

    /// 4K is not offered again until the app is updated and may do better.
    private func bigFailed(of recording: Recording) {
        BigFilm.failed()
        offersBig = false
        if self.recording === recording { reduced = true }
    }

    /// The space was taken by something else while the video was made.
    private func ranOut(_ need: Int64, of recording: Recording) {
        guard self.recording === recording else { return }
        self.recording = nil
        output = .noSpace(need)
    }

    private func progress(_ part: Double, of recording: Recording) {
        guard self.recording === recording else { return }
        output = .recording(part)
    }

    private func finish(_ outcome: FilmOutcome, url: URL, of recording: Recording) {
        guard self.recording === recording else { return }
        self.recording = nil
        switch outcome {
        case .whole: output = .done(url, .not)
        case .stopped: output = .none
        case .failed(let message):
            NSLog("The trip video failed: %@", message)
            output = .failed(message)
        }
    }

    func cancel() {
        guard let recording else { return }
        recording.stop()
        self.recording = nil
        output = .none
    }

    /// Adds the finished video to Photos; asks for the permission to add, and
    /// for no other.
    func save() async {
        guard case .done(let url, let saving) = output, saving != .working, saving != .saved else { return }
        output = .done(url, .working)
        let result: Saving
        switch await PHPhotoLibrary.requestAuthorization(for: .addOnly) {
        case .authorized, .limited:
            result = await Self.add(url) ? .saved : .failed
        default:
            result = .denied
        }
        if case .done(url, _) = output { output = .done(url, result) }
    }

    private nonisolated static func add(_ url: URL) async -> Bool {
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .video, fileURL: url, options: nil)
            }
            return true
        } catch {
            NSLog("The trip video was not saved: %@", error.localizedDescription)
            return false
        }
    }
}

/// Whether this device is offered videos in 4K.
enum BigFilm {
    private static let key = "film.uhdFailed"
    private static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "" }

    /// Every device of iOS 17 has an encoder for 4K; memory is what the small
    /// ones lack. One sold with 4 GB reports a little less.
    static func enough(memory: UInt64) -> Bool { memory >= 3_500_000_000 }

    static var offered: Bool {
        enough(memory: ProcessInfo.processInfo.physicalMemory) && UserDefaults.standard.string(forKey: key) != version
    }

    static func failed() { UserDefaults.standard.set(version, forKey: key) }
}
