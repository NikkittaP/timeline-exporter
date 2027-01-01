import SwiftUI
import UniformTypeIdentifiers

/// The open files: what each one covers, a way to take one out, and the two
/// ways to bring in more. Opened from the file's name in the header, and by
/// itself when a file did not open.
struct FilesSheet: View {
    @Environment(TimelineStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.windowSizeClass) private var windowClass
    @State private var importing = false
    @State private var replaces = false

    var body: some View {
        NavigationStack {
            Form {
                if case .loading(let info) = store.phase {
                    Section { LoadingRow(info: info) }
                } else if let files = store.files {
                    list(files)
                    Section {
                        pickButton("files_add", symbol: "plus", replace: false)
                            .accessibilityIdentifier("addFiles")
                        pickButton("files_replace", symbol: "folder", replace: true)
                            .accessibilityIdentifier("replaceFiles")
                    } footer: {
                        Text(note(files))
                    }
                    .disabled(store.merging)
                }
            }
            .navigationTitle(L.s("files_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L.s("whats_new_close")) { dismiss() }
                        .accessibilityIdentifier("filesClose")
                }
            }
            .timelineImporter(isPresented: $importing) { urls in
                Task {
                    await store.open(urls: urls, replace: replaces)
                    // A file that did not open is what this sheet has to say.
                    if store.files?.failedCount == 0 { dismiss() }
                }
            }
        }
        // At half height an iPad cut off Add files and Replace files.
        .presentationDetents(filterSheetDetents(windowClass))
        .presentationDragIndicator(windowClass == .regular ? .hidden : .visible)
    }

    @ViewBuilder
    private func list(_ files: FileSet) -> some View {
        Section {
            ForEach(files.files) { file in
                row(file, in: files)
            }
        } header: {
            if files.keptPrevious {
                Text(L.s("files_kept_previous"))
                    .font(.callout)
                    .foregroundStyle(.red)
                    .textCase(nil)
            }
        }
        if files.conflictDays > 0 {
            Section {
                Label {
                    OptionLabel(
                        title: L.plural("files_conflict_days", files.conflictDays),
                        hint: L.s("files_conflict_explained")
                    )
                } icon: {
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange)
                }
                .accessibilityIdentifier("filesConflicts")
            }
        }
    }

    private func row(_ file: TimelineFile, in files: FileSet) -> some View {
        HStack(spacing: 12) {
            if files.canRemove(file) {
                Button {
                    Task { await store.remove(file) }
                } label: {
                    Image(systemName: "minus.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.white, .red)
                        .frame(minWidth: 30, minHeight: Design.minTarget)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .disabled(store.merging)
                .accessibilityLabel(L.f("files_remove", file.name))
            } else {
                Image(systemName: "doc.text.fill")
                    .foregroundStyle(.tint)
                    .frame(minWidth: 30)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(file.name)
                    .lineLimit(1)
                    .truncationMode(.middle)
                if let problem = file.problem {
                    Text(problem.label).font(.footnote).foregroundStyle(.red)
                } else {
                    Text(details(file, alone: files.files.count == 1))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                }
            }
            .accessibilityElement(children: .combine)
        }
    }

    /// Alone: what kind of file it is, for the figures are in the header.
    private func details(_ file: TimelineFile, alone: Bool) -> String {
        let range = file.range.map { Fmt.dayRange($0.lowerBound, $0.upperBound) }
        let rest = alone ? store.timeline?.formatLabel : L.plural("points_count", file.pointCount)
        return (alone ? [rest, range] : [range, rest]).compactMap { $0 }.joined(separator: " · ")
    }

    private func note(_ files: FileSet) -> String {
        let originals = L.s("files_originals")
        guard files.repeatedPoints > 0 else { return originals }
        // Two sentences: the first closes as the second does.
        let stops = ".。।"
        let stop = originals.last.flatMap { stops.contains($0) ? String($0) : nil } ?? "."
        let first = L.plural("files_repeated", files.repeatedPoints)
        let closed = first.last.map(stops.contains) == true ? first : first + stop
        return closed + (stop == "。" ? "" : " ") + originals
    }

    private func pickButton(_ key: String, symbol: String, replace: Bool) -> some View {
        Button {
            replaces = replace
            importing = true
        } label: {
            Label(L.s(key), systemImage: symbol)
        }
    }
}

extension View {
    /// The system's file picker, for one Timeline file or several. A cancelled
    /// one calls nothing.
    func timelineImporter(isPresented: Binding<Bool>, onPick: @escaping ([URL]) -> Void) -> some View {
        fileImporter(isPresented: isPresented, allowedContentTypes: [.json, .data], allowsMultipleSelection: true) { result in
            if case .success(let urls) = result, !urls.isEmpty { onPick(urls) }
        }
    }
}
