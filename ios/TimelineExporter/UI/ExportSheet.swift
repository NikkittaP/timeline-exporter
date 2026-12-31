import SwiftUI

extension TimelineStore {
    /// What an export writes now, and how much of it: "Track — 313 points",
    /// "12 trips", "40 places". A trip or place count names its kind already;
    /// "Trip — 1 trip" said it twice. Shown on the Export bar and again in the
    /// sheet, so the two agree.
    var exportWritesText: String {
        switch contentKind {
        case .track:
            return L.f("export_writes_value", L.s("content_track"), L.plural("points_count", filteredCount))
        case .trips:
            return L.plural("trips_count", markedTripCount)
        case .places:
            return L.plural("places_count", places.count)
        }
    }

    /// Trips listed, none ticked: there is nothing to write until one is.
    /// The Export bar's button and the sheet's run button both wait for it.
    var noTripsMarked: Bool {
        contentKind == .trips && !visibleTrips.isEmpty && markedTripCount == 0
    }

    /// "Export track", "Export trips", "Export trip", "Export places".
    var exportTitle: String {
        switch contentKind {
        case .track: L.s("step_export_track")
        case .trips: markedTripCount == 1 ? L.s("step_export_trip") : L.s("step_export_trips")
        case .places: L.s("step_export_places")
        }
    }
}

/// The export, opened from the Export bar: a data file in one of four formats,
/// saved or sent, or the Map image. Two things, in two sections; the Map image
/// is a feature of its own, not a fifth format.
struct ExportSheet: View {
    @Environment(TimelineStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.windowSizeClass) private var windowClass
    @AppStorage("export_format") private var formatRaw = ExportFormatChoice.gpx.rawValue
    @State private var mapImage = false
    @State private var film: FilmSubject?
    /// The size for the Map image sheet on a wide window.
    let wideMapImage: CGSize?

    private var format: ExportFormatChoice { ExportFormatChoice(rawValue: formatRaw) ?? .gpx }

    var body: some View {
        @Bindable var store = store
        NavigationStack {
            Form {
                Section {
                    LabeledContent(L.s("export_writes_label")) {
                        Text(store.exportWritesText).monospacedDigit().multilineTextAlignment(.trailing)
                    }
                    .accessibilityIdentifier("exportWrites")
                    Picker(L.s("map_image_format"), selection: $formatRaw) {
                        ForEach(ExportFormatChoice.allCases) { Text($0.displayName).tag($0.rawValue) }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .accessibilityIdentifier("exportFormat")
                    Picker(selection: $store.shareInstead) {
                        Text(L.s("export_action_save")).tag(false)
                        Text(L.s("export_action_share")).tag(true)
                    } label: {
                        EmptyView()
                    }
                    .pickerStyle(.segmented)
                    if store.contentKind == .trips {
                        separateFilesToggle
                    }
                } header: {
                    StepHeader(title: L.s("ios_export_data_file"))
                }

                // A section of its own: as the last row of the card above, the
                // button cut the card off flat and stuck to its lower edge.
                Section {
                    VStack(spacing: 8) {
                        runButton
                        status
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 16)
                    }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                }

                if store.contentKind != .places {
                    Section {
                        mapImageRow
                    }
                }
                if !store.visibleTrips.isEmpty {
                    Section {
                        filmRow
                    }
                }
            }
            // The same step between the card, the button and the two entries.
            .listSectionSpacing(16)
            .navigationTitle(store.exportTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L.s("whats_new_close")) { dismiss() }
                        .accessibilityIdentifier("exportClose")
                }
            }
        }
        // On a phone the sheet is two short sections: at full height half of it
        // was empty, and the map it exports was hidden. It opens at half
        // height, the map above it, and drags up like the filter sheets. On a
        // small iPhone or with large text the form is taller than half: a
        // swipe up first takes the sheet to full height, then scrolls it,
        // and the grabber says it can be pulled up.
        .presentationDetents(filterSheetDetents(windowClass))
        .presentationDragIndicator(windowClass == .regular ? .hidden : .visible)
        .presentationContentInteraction(.resizes)
    }

    /// With one trip marked there is nothing to separate: the switch waits,
    /// off, and keeps its setting.
    private var separateFilesToggle: some View {
        @Bindable var store = store
        let separable = store.markedTripCount > 1
        return Toggle(isOn: separable ? $store.separateTripFiles : .constant(false)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L.s("trips_separate_files"))
                Text(store.exportsTripFiles ? L.plural("trips_files_zip", store.markedTripCount) : L.s("trips_one_file"))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .disabled(!separable)
        .accessibilityIdentifier("separateTripFiles")
    }

    private var runButton: some View {
        Button {
            Task { await store.export(format) }
        } label: {
            Label(
                L.f(store.shareInstead ? "ios_export_run_share" : "ios_export_run_save", store.exportsTripFiles ? "\(format.displayName) (ZIP)" : format.displayName),
                systemImage: store.shareInstead ? "square.and.arrow.up" : "square.and.arrow.down"
            )
            .actionLabelWidth()
        }
        .buttonStyle(.borderedProminent)
        .controlSize(.large)
        .disabled(store.exportState == .working || noTripsMarked)
        .accessibilityIdentifier("exportRun")
        .frame(maxWidth: .infinity)
    }

    /// The video is of trips in every mode; which ones, its screen can change.
    private var filmRow: some View {
        Button {
            let marked = store.contentKind == .trips && store.tripsNarrowed && store.markedTripCount > 0
            film = marked ? .marked : .all
        } label: {
            entry("film_title", hint: "film_entry_hint") { FilmThumbnail() }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("film")
        .sheet(item: $film) { FilmSheet(subject: $0, wide: wideMapImage) }
    }

    private var mapImageRow: some View {
        Button {
            mapImage = true
        } label: {
            entry("map_image_export_entry", hint: "ios_map_image_entry_hint") { MapImageThumbnail() }
        }
        .buttonStyle(.plain)
        .disabled(!store.canMakeMapImage)
        .opacity(store.canMakeMapImage ? 1 : 0.5)
        .accessibilityIdentifier("mapImage")
        // On the row, not the Section: from there the sheet never showed.
        .sheet(isPresented: $mapImage) {
            MapImageSheet(wide: wideMapImage)
        }
    }

    /// A picture of what a screen makes, its name and a word about it.
    private func entry(_ title: String, hint: String, @ViewBuilder picture: () -> some View) -> some View {
        HStack(spacing: 14) {
            picture()
                .frame(width: 60, height: 60)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(L.s(title))
                    .font(.headline)
                Text(L.s(hint))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.forward")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
    }

    @ViewBuilder private var status: some View {
        switch store.exportState {
        case .idle where noTripsMarked:
            Text(L.s("trips_checked_zero")).foregroundStyle(.orange)
        case .idle:
            EmptyView()
        case .working:
            HStack(spacing: 6) {
                ProgressView()
                Text(L.s("export_writing"))
            }
        case .saved(let kind, let count, let fileName, let folder):
            VStack(alignment: .leading, spacing: 2) {
                Text(L.f(Self.key("export_success", kind), Fmt.grouped(count), fileName ?? L.s("export_fallback_filename")))
                    .foregroundStyle(.green)
                if let folder {
                    Text(L.f("export_saved_folder", folder))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        case .shared(let kind, let count, let formatName):
            Text(L.f(Self.key("export_shared", kind), Fmt.grouped(count), formatName))
        case .nothing(let kind):
            Text(L.s(kind == .track ? "export_error_no_points" : Self.key("export_error_no", kind)))
                .foregroundStyle(.orange)
        case .failed(let formatName, let detail):
            Text(L.f("export_error_generic", formatName, detail)).foregroundStyle(.red)
        }
    }

    private var noTripsMarked: Bool { store.noTripsMarked }

    /// export_success, export_success_trips, export_success_places and the like.
    private static func key(_ base: String, _ kind: ContentKind) -> String {
        switch kind {
        case .track: base
        case .trips: base + "_trips"
        case .places: base + "_places"
        }
    }
}
