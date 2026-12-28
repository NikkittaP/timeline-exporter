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

    /// Room for the phone to go on living besides the video.
    private static let spareBytes: Int64 = 50_000_000

    func record(_ name: String) {
        guard !busy, let film else { return }
        picture = nil
        let url: URL
        do {
            url = try TimelineStore.freshTemporaryDirectory("Film").appendingPathComponent(name)
        } catch {
            output = .failed(TimelineStore.describe(error))
            return
        }
        let need = film.bytes + Self.spareBytes
        if let free = try? url.deletingLastPathComponent().resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
            .volumeAvailableCapacityForImportantUsage, free > 0, free < need {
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
            let outcome = film.record(to: url) { part in
                let percent = Int(part * 100)
                if percent != shown {
                    shown = percent
                    Task { @MainActor in self.progress(part, of: recording) }
                }
                return recording.goesOn
            }
            Task { @MainActor in self.finish(outcome, url: url, of: recording) }
        }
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
