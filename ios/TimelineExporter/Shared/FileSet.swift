import Foundation
import Shared

/// One file the user picked: what it holds, or why it did not open.
struct TimelineFile: Identifiable, @unchecked Sendable {
    enum Problem {
        case notTimeline, unreadable, outOfMemory

        var label: String {
            switch self {
            case .notTimeline: L.s("files_not_timeline")
            case .unreadable: L.s("files_unreadable")
            case .outOfMemory: L.s("files_no_memory")
            }
        }
    }

    fileprivate let picked: PickedFile

    var id: ObjectIdentifier { ObjectIdentifier(picked) }
    var name: String { picked.name ?? "" }
    var opened: Bool { picked.opened }
    var pointCount: Int { Int(picked.pointCount) }

    var problem: Problem? {
        guard let problem = picked.problem else { return nil }
        if problem == FileProblem.outOfMemory { return .outOfMemory }
        return problem == FileProblem.notTimeline ? .notTimeline : .unreadable
    }

    /// The days it covers, or nil without points.
    var range: ClosedRange<Date>? {
        guard picked.pointCount > 0 else { return nil }
        let first = Date(timeIntervalSince1970: Double(picked.firstPointMillis) / 1000)
        let last = Date(timeIntervalSince1970: Double(picked.lastPointMillis) / 1000)
        return min(first, last)...max(first, last)
    }

    /// The failure, as the screen without any data shows it.
    var outcome: OpenOutcome {
        switch problem {
        case .outOfMemory: .outOfMemory
        case .notTimeline: .wrongFile
        case .unreadable, nil: .failed(errorClass: picked.errorClass ?? "Error", message: picked.errorMessage)
        }
    }
}

/// The open files and the one timeline they make (the shared OpenFiles).
/// Immutable: while others load, or when they fail, this one stays whole.
final class FileSet: @unchecked Sendable {
    enum Outcome {
        case opened(FileSet)
        /// Nothing opened and nothing was open before; the first file says why.
        case failed(TimelineFile)
    }

    private let open: OpenFiles
    let core: CoreTimeline
    let files: [TimelineFile]
    let repeatedPoints: Int
    let conflictDays: Int
    let keptPrevious: Bool

    var openedCount: Int { files.filter(\.opened).count }
    var failedCount: Int { files.count - openedCount }

    /// The name of the only open file; nil with several.
    var onlyName: String? {
        let opened = files.filter(\.opened)
        return opened.count == 1 ? opened[0].name : nil
    }

    private init(_ open: OpenFiles, previous: FileSet?) {
        self.open = open
        // The same data keeps its session, and with it everything worked out
        // from it.
        if let previous, open.hasDataOf(other: previous.open) {
            core = previous.core
        } else {
            core = CoreTimeline(open.session())
        }
        files = open.files.map(TimelineFile.init(picked:))
        repeatedPoints = Int(open.repeatedPoints)
        conflictDays = Int(open.conflictDayCount)
        keptPrevious = open.keptPrevious
    }

    func canRemove(_ file: TimelineFile) -> Bool { open.canRemove(file: file.picked) }

    /// Without [file], merged again from the others. Blocks.
    func without(_ file: TimelineFile) -> FileSet {
        FileSet(OpenFilesKt.removePickedFile(files: open, file: file.picked), previous: self)
    }

    /// Read [urls] and put them beside the files of [previous], or in their
    /// place when [replace]. Blocks: call off the main thread. [progress] is
    /// called on this thread and covers all of the files together.
    static func open(
        urls: [URL], previous: FileSet?, replace: Bool, progress: @escaping (LoadProgressInfo) -> Void
    ) -> Outcome {
        let sizes = urls.map { url -> Int64? in
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            return (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize.map(Int64.init)
        }
        let known = sizes.compactMap { $0 }
        let total = known.count == urls.count ? known.reduce(0, +) : 0
        var before: Int64 = 0
        var picked: [PickedFile] = []
        // One after another, never two at once: memory stays what the largest
        // needs on top of the points already kept.
        for (url, size) in zip(urls, sizes) {
            picked.append(read(url: url) { info in
                progress(urls.count == 1 ? info : info.within(size: size, before: before, total: total))
            })
            before += size ?? 0
        }
        guard let open = OpenFilesKt.openPickedFiles(previous: previous?.open, picked: picked, replace: replace) else {
            return .failed(TimelineFile(picked: picked[0]))
        }
        return .opened(FileSet(open, previous: previous))
    }

    /// Read one file, security-scoped or not, iCloud included: the
    /// coordinator downloads it first.
    private static func read(url: URL, progress: @escaping (LoadProgressInfo) -> Void) -> PickedFile {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }

        let name = url.lastPathComponent
        var result: PickedFile?
        var coordinationError: NSError?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &coordinationError) { readURL in
            result = OpenFilesKt.pickedFile(name: name, result: read(path: readURL.path(percentEncoded: false), progress: progress))
        }
        if let result, coordinationError == nil { return result }
        return PickedFile(
            name: name,
            timeline: nil,
            problem: FileProblem.unreadable,
            errorClass: coordinationError?.domain ?? "NSFileCoordinator",
            errorMessage: coordinationError?.localizedDescription
        )
    }

    /// [progress] is called at most every 1/2 percent.
    private static func read(path: String, progress: @escaping (LoadProgressInfo) -> Void) -> OpenResult {
        var lastFraction = -1.0
        var lastSorting = false
        return TimelineSessionKt.openTimelineFile(path: path) { p in
            let fraction = p.fraction >= 0 ? p.fraction : nil
            let shown = fraction ?? 0
            // The parser reports every 100 segments; the screen needs far less.
            if p.isSorting == lastSorting && abs(shown - lastFraction) < 0.005 && fraction != nil {
                return
            }
            lastFraction = shown
            lastSorting = p.isSorting
            progress(LoadProgressInfo(
                sorting: p.isSorting,
                bytesRead: p.bytesRead,
                totalBytes: p.totalBytes >= 0 ? p.totalBytes : nil,
                fraction: fraction
            ))
        }
    }
}

private extension LoadProgressInfo {
    /// One file's progress as a part of all of them. [total] is 0 when a size
    /// is unknown.
    func within(size: Int64?, before: Int64, total: Int64) -> LoadProgressInfo {
        var info = self
        info.bytesRead = before + bytesRead
        info.totalBytes = total > 0 ? total : nil
        if total > 0, let size, let fraction {
            info.fraction = (Double(before) + fraction * Double(size)) / Double(total)
        } else {
            info.fraction = nil
        }
        return info
    }
}
