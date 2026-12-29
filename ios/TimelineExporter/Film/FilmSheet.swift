import SwiftUI
import UIKit

/// The trip video screen: a live preview, what it is about, its style, and the
/// button that records it. The page is the app's own; all it borrows from the
/// video is the light around the preview, in the colour of the style.
struct FilmSheet: View {
    @Environment(TimelineStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.horizontalSizeClass) private var sizeClass
    @AppStorage(FilmCard.seenKey) private var seen = false
    /// The size to ask for on a wide window, as for the Map image.
    private let wide: CGSize?
    /// The trip it was opened on stays on offer.
    private let trip: Int64?

    init(subject: FilmSubject, wide: CGSize?) {
        self.wide = wide
        if case .trip(let key) = subject { trip = key } else { trip = nil }
        _subject = State(initialValue: subject)
        if #available(iOS 18, *), let wide {
            _sheetSize = State(initialValue: wide)
        }
    }

    @State private var model = FilmModel()
    @State private var subject: FilmSubject
    @State private var look = FilmLook.night
    @State private var landscape = false
    // Each format keeps its own switch while the other is chosen.
    @State private var social = false
    @State private var uhd = false
    @State private var hideHome = true
    // Someone who turned animations off gets a still picture and a play button.
    @State private var playing = !UIAccessibility.isReduceMotionEnabled && UIAccessibility.isVideoAutoplayEnabled
    @State private var sheetSize = CGSize(width: 390, height: 700)
    @State private var host = SheetHost()
    /// The settings at their full height, once laid out.
    @State private var settingsHeight: CGFloat?
    /// Of the video planned last. Kept while the next one is planned: the line
    /// about it coming and going would resize the picture above.
    @State private var picked: Picked?

    private var framing: FilmFraming { landscape ? .wide : social ? .social : .full }

    private struct Picked {
        let scenes: Int
        let trips: Int
    }

    private struct Order: Equatable {
        let subject: FilmSubject
        let trips: [Int64]
        let look: FilmLook
        let framing: FilmFraming
        let hideHome: Bool
    }

    /// The system's own sheet on an iPad upright is 640 high, and the settings
    /// had to be scrolled under a small picture. A lower window cuts it down.
    private static let uprightSheetHeight: CGFloat = 950

    /// Beside the settings on a wide sheet, and on a phone on its side, where
    /// an upright picture over them would be a stamp.
    private var twoColumns: Bool {
        sheetSize.width >= MapImagePreviewFrame.twoColumnMinWidth
            || (sheetSize.width > sheetSize.height && sheetSize.width >= 500)
    }

    private var controlsWidth: CGFloat { min(400, sheetSize.width * 0.55) }

    /// An iPad's sheet: tall enough for the picture and all of the settings.
    /// Read off the sheet too, whose own size class may be compact.
    private var roomy: Bool { sizeClass == .regular || sheetSize.width >= 500 }

    /// Upright the settings scroll under the picture and need room themselves,
    /// more of it with large letters. In a roomy sheet this is the least the
    /// picture gets, and it takes what the settings leave.
    private var uprightHeight: CGFloat {
        let share = roomy ? 0.35 : typeSize.isAccessibilitySize ? 0.35 : sheetSize.height < 700 ? 0.44 : 0.5
        return min(sheetSize.height * share, (sheetSize.width - 40) * 16 / 9)
    }

    var body: some View {
        let offers = FilmChoice.offers(trips: store.visibleTrips, marked: store.markedTrips, trip: trip)
        // "All years" of a file with a single year is that year.
        let choice = offers.first { $0.subject == subject } ?? offers.first
        NavigationStack {
            Group {
                if let choice {
                    page(offers, choice)
                } else {
                    PanelNote(text: L.s(store.tripList.noHome ? "trips_no_home" : "trips_none"), symbol: "film")
                }
            }
            .navigationTitle(L.s("film_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    // A minute of recording must not go by accident; Cancel is for that.
                    Button(L.s("preview_close")) { dismiss() }
                        .disabled(model.busy)
                        .accessibilityIdentifier("filmClose")
                }
            }
        }
        .interactiveDismissDisabled(model.busy)
        .onAppear { seen = true }
        .onChange(of: model.busy) { _, busy in UIApplication.shared.isIdleTimerDisabled = busy }
        .onDisappear {
            model.cancel()
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .onGeometryChange(for: CGSize.self, of: { $0.size }) { size in
            sheetSize = size
            if #available(iOS 18, *) {
                let host = host, wide = wide
                Task { @MainActor in host.relayout(wide: wide, force: false) }
            }
        }
        .background(SheetHostProbe(host: host))
        .modifier(MapImageSheetSizing(wide: wide, host: host, uprightHeight: Self.uprightSheetHeight))
        .onChange(of: wide) { _, new in
            if #available(iOS 18, *) {
                let host = host
                Task { @MainActor in host.relayout(wide: new, force: true) }
            }
        }
    }

    private func page(_ offers: [FilmChoice], _ choice: FilmChoice) -> some View {
        // The preview is one and the same view on both sides of a turn. As a
        // row of the Form it was made anew, and the new one waited for ever.
        let layout = twoColumns ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        return layout {
            FilmPreview(model: model, framing: framing, playing: $playing)
                .frame(minHeight: twoColumns ? nil : uprightHeight,
                       maxHeight: twoColumns || roomy ? .infinity : uprightHeight)
                .padding(twoColumns ? (sheetSize.height < 500 ? 12 : 24) : 8)
                .frame(maxWidth: .infinity)
            VStack(spacing: 0) {
                settings(offers, choice)
                actions(choice)
            }
            .frame(width: twoColumns ? controlsWidth : nil)
            // On an iPad upright the settings take the height they need, and
            // the picture what is left.
            .layoutPriority(1)
        }
        .background { light }
        .task(id: Order(subject: choice.subject, trips: choice.trips.map(\.key), look: look,
                        framing: framing, hideHome: hideHome)) {
            guard let timeline = store.timeline else { return }
            await model.show(timeline, choice: choice, hideHome: hideHome, look: look, framing: framing)
            guard !Task.isCancelled else { return }
            picked = model.film.map { Picked(scenes: $0.sceneCount, trips: $0.tripCount) }
        }
    }

    /// Not a Form: that cuts its rows to the rounded corners of their section,
    /// and with them the outline of the first and the last style.
    private func settings(_ offers: [FilmChoice], _ choice: FilmChoice) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(spacing: 8) {
                    subjects(offers, choice)
                    styles
                }
                .disabled(model.busy)
                format
                VStack(alignment: .leading, spacing: 8) {
                    option(L.s("film_hide_home"), L.s("film_hide_home_note"), $hideHome, id: "filmHideHome")
                    VStack(alignment: .leading, spacing: 6) {
                        if let picked, picked.scenes < picked.trips {
                            Text(L.f("film_picked", Fmt.grouped(picked.scenes), Fmt.grouped(picked.trips)))
                        }
                        Text(verbatim: Self.sources)
                    }
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            // At the end of the scroll the last line is clear of the fade.
            .padding(.bottom, Self.fade)
            .onGeometryChange(for: CGFloat.self, of: { $0.size.height }) { settingsHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(maxHeight: !twoColumns && roomy ? settingsHeight ?? .infinity : .infinity)
        // What scrolls fades out above the button, which so needs no bar of
        // its own: over the light of the page a bar was a white rectangle.
        .mask {
            VStack(spacing: 0) {
                Color.black
                LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom)
                    .frame(height: Self.fade)
            }
        }
    }

    private static let fade: CGFloat = 16

    /// Names and licences only, so there is nothing to translate.
    private static let sources = "© GeoNames (CC BY 4.0), Natural Earth. Roboto, Noto Serif, JetBrains Mono (SIL OFL 1.1)."

    /// Behind the whole page, so that it fades out instead of ending at an edge.
    private var light: some View {
        GeometryReader { geo in
            let size = geo.size
            RadialGradient(
                colors: [look.glow.opacity(0.34), look.glow.opacity(0.12), look.glow.opacity(0)],
                center: twoColumns ? UnitPoint(x: max(0, (size.width - controlsWidth) / 2 / max(1, size.width)), y: 0.5)
                    : UnitPoint(x: 0.5, y: 0.25),
                startRadius: 0,
                endRadius: twoColumns ? size.height * 0.8 : size.width * 0.85
            )
            .animation(.easeInOut(duration: 0.6), value: look)
        }
        .background(Color(.systemGroupedBackground))
        .ignoresSafeArea()
    }

    private func subjects(_ offers: [FilmChoice], _ choice: FilmChoice) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(offers) { offer in
                    PresetChip(title: offer.label, selected: offer.subject == choice.subject) { subject = offer.subject }
                        .accessibilityIdentifier("filmSubject")
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    private var styles: some View {
        HStack(spacing: 10) {
            ForEach(FilmLook.allCases) { style in
                let selected = style == look
                Button { look = style } label: {
                    VStack(spacing: 6) {
                        FilmMiniature(look: style)
                            .frame(height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        Text(style.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(selected ? Color.accentColor : Color.primary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.6)
                    }
                    .padding(6)
                    .frame(maxWidth: .infinity)
                    .background(selected ? Color.accentColor.opacity(0.15) : .clear,
                                in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .strokeBorder(selected ? Color.accentColor : .clear, lineWidth: 1.5)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier("filmStyle-\(style.rawValue)")
            }
        }
    }

    /// Upright or wide, and the switch that belongs to it.
    private var format: some View {
        VStack(spacing: 8) {
            Picker(selection: $landscape) {
                Text(L.s("film_layout_vertical")).tag(false)
                Text(L.s("film_layout_wide")).tag(true)
            } label: {
                EmptyView()
            }
            .pickerStyle(.segmented)
            .disabled(model.busy)
            .accessibilityIdentifier("filmFraming")
            if !landscape {
                option(L.s("film_social"), L.s("film_social_note"), $social, id: "filmSocial")
            } else if model.offersBig {
                option("4K", L.s("film_uhd_note"), $uhd, id: "filmUhd")
                    .onChange(of: uhd) { model.forget() }
            }
        }
    }

    /// A switch with its name and what it does, on a card.
    private func option(_ title: String, _ note: String, _ isOn: Binding<Bool>, id: String) -> some View {
        Toggle(isOn: isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(note).font(.footnote).foregroundStyle(.secondary)
            }
        }
        .disabled(model.busy)
        .accessibilityIdentifier(id)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    /// What can be done now: record, wait, or take the finished video away.
    private func actions(_ choice: FilmChoice) -> some View {
        VStack(spacing: 8) {
            switch model.output {
            case .recording(let part):
                HStack {
                    Text(L.f("film_making", part.formatted(.percent.precision(.fractionLength(0)))))
                        .font(.subheadline.weight(.semibold))
                        .monospacedDigit()
                    Spacer()
                    Button(L.s("date_dialog_cancel")) { model.cancel() }
                        .accessibilityIdentifier("filmCancel")
                }
                ProgressView(value: part)
                note(L.s("film_making_note"), .secondary)
            case .done(let url, let saving):
                result(url, saving).padding(.bottom, 4)
                if model.reduced { note(L.s("film_uhd_failed"), .secondary) }
                if saving == .saved {
                    // Nothing is left to save: a grey button would only ask why.
                    shareButton(url).buttonStyle(.borderedProminent)
                } else {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 12) {
                            saveButton(saving)
                            shareButton(url).buttonStyle(.bordered)
                        }
                        VStack(spacing: 8) {
                            saveButton(saving)
                            shareButton(url).buttonStyle(.bordered)
                        }
                    }
                }
            case .none, .noSpace, .failed:
                if case .noSpace(let bytes) = model.output {
                    FilmResultCard(kind: .failed, title: L.f("film_no_space", ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)))
                }
                if case .failed(let reason) = model.output {
                    FilmResultCard(kind: .failed, title: L.s("film_error"))
                    // Not translated: it is there to be sent to the developer.
                    Text(verbatim: reason)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityIdentifier("filmFailure")
                }
                Button { model.record(choice.fileName, big: landscape && uhd && model.offersBig) } label: {
                    Label(L.s("film_make"), systemImage: "film").lineLimit(1).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(model.film == nil)
                .accessibilityIdentifier("filmMake")
            }
        }
        .padding(.horizontal)
        .padding(.vertical, 10)
    }

    private func note(_ text: String, _ color: Color) -> some View {
        Text(text).font(.footnote).foregroundStyle(color).frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func result(_ url: URL, _ saving: FilmModel.Saving) -> some View {
        switch saving {
        case .denied:
            FilmResultCard(kind: .failed, title: L.s("ios_film_photos_denied")) {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
        case .failed:
            FilmResultCard(kind: .failed, title: L.s("film_save_error"))
        case .not, .working, .saved:
            // One card for both, so that its mark turns into the tick.
            FilmResultCard(kind: saving == .saved ? .saved : .ready,
                           title: L.s(saving == .saved ? "film_saved" : "film_ready"), detail: facts(url))
        }
    }

    /// How long the video is and what it weighs.
    private func facts(_ url: URL) -> String {
        let length = model.film.map { Duration.seconds($0.seconds).formatted(.time(pattern: .minuteSecond)) }
        let bytes = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize
        let size = bytes.map { ByteCountFormatter.string(fromByteCount: Int64($0), countStyle: .file) }
        return [length, size].compactMap { $0 }.joined(separator: " · ")
    }

    private func saveButton(_ saving: FilmModel.Saving) -> some View {
        Button { Task { await model.save() } } label: {
            Label {
                Text(L.s("film_save")).lineLimit(1)
            } icon: {
                if saving == .working { ProgressView() } else { Image(systemName: "square.and.arrow.down") }
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.borderedProminent)
        .controlSize(.large)
        .disabled(saving == .working)
        .accessibilityIdentifier("filmSave")
    }

    private func shareButton(_ url: URL) -> some View {
        Button { FileActions.present(url: url, share: true) { _ in } } label: {
            Label(L.s("film_share"), systemImage: "square.and.arrow.up").lineLimit(1).frame(maxWidth: .infinity)
        }
        .controlSize(.large)
        .accessibilityIdentifier("filmShare")
    }
}
