import SwiftUI
import UIKit
import os

/// The Map image screen: a preview of the picture and its choices, then
/// Save (Files) or Share (which also offers Save Image to Photos).
struct MapImageSheet: View {
    @Environment(TimelineStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.colorScheme) private var colorScheme
    /// The size to ask for on a wide window; nil keeps the system's sheet.
    /// Decided by the page: a sheet's own size class says little about the iPad.
    private let wide: CGSize?

    init(wide: CGSize?) {
        self.wide = wide
        // Laid out for the size it is about to get, not as a column first.
        if #available(iOS 18, *), let wide {
            _sheetSize = State(initialValue: wide)
        }
    }

    @AppStorage("map_image_aspect") private var aspectRaw = MapImageAspect.portrait.rawValue
    @AppStorage("map_image_resolution") private var resolutionRaw = MapImageResolution.standard.rawValue
    /// Digits as typed; "" until Custom is first picked.
    @AppStorage("map_image_custom_width") private var customWidth = ""
    @AppStorage("map_image_custom_height") private var customHeight = ""
    @AppStorage("map_image_format") private var formatRaw = MapImageFormat.png.rawValue
    @AppStorage("map_image_show_stats") private var showStats = true
    @AppStorage("map_image_show_endpoints") private var showEndpoints = true
    @AppStorage("map_image_color_by_day") private var colorByDay = true
    /// "1" or "0" once chosen; until then the picture follows the appearance:
    /// someone reading in the dark most likely wants a dark map.
    @AppStorage("map_image_dark_map") private var darkMapRaw = ""

    private var darkMap: Bool { darkMapRaw.isEmpty ? colorScheme == .dark : darkMapRaw == "1" }

    private var darkMapBinding: Binding<Bool> {
        Binding(get: { darkMap }, set: { darkMapRaw = $0 ? "1" : "0" })
    }

    @State private var content: (line: MapLine, stats: ImageStats?, placeCount: Int?)?
    /// Bumped each time [content] arrives, so the preview follows it.
    @State private var contentVersion = 0
    @State private var preview: UIImage?
    @State private var rendering = false
    @State private var renderFailed = false
    /// The newest render: an older one finishing late must not touch the screen.
    @State private var renderID = 0
    @State private var busy: String?
    @State private var message: String?
    @State private var failed = false

    /// The aspect picker's tag for a typed size.
    private static let customTag = "custom"
    private var custom: Bool { aspectRaw == Self.customTag }
    private var aspect: MapImageAspect { MapImageAspect(rawValue: aspectRaw) ?? .portrait }
    private var resolution: MapImageResolution { MapImageResolution(rawValue: resolutionRaw) ?? .standard }
    private var format: MapImageFormat { MapImageFormat(rawValue: formatRaw) ?? .png }

    private var customProblem: CustomSizeProblem? {
        custom ? CustomSizeProblem.of(width: Int(customWidth), height: Int(customHeight)) : nil
    }
    private var customSpec: MapImageSpec? {
        guard custom, customProblem == nil, let w = Int(customWidth), let h = Int(customHeight) else { return nil }
        return .custom(widthPx: w, heightPx: h)
    }

    /// What Save and Share write: exactly the typed size for Custom, never
    /// less; nil while that size cannot be drawn.
    private var spec: MapImageSpec? {
        custom ? customSpec : MapImageSpec(aspect: aspect, resolution: resolution)
    }
    /// What the preview renders: Standard, or a custom size scaled down to
    /// about Standard's pixels with the same framing.
    private var previewSpec: MapImageSpec? {
        custom ? customSpec?.preview() : MapImageSpec(aspect: aspect)
    }
    /// The frame's shape, kept while a typed size is not yet usable.
    private var frameSpec: MapImageSpec { previewSpec ?? MapImageSpec(aspect: aspect) }

    /// Only the track has days to colour; trips are coloured per trip.
    private var showsColorByDay: Bool { store.contentKind == .track }

    /// What the line depends on; a change fetches it again.
    private var contentKey: String { showsColorByDay ? "\(colorByDay)" : "line" }

    /// What the preview depends on; a change renders it again.
    private var previewKey: String {
        let size = previewSpec.map { "\($0.widthPx)x\($0.heightPx)" } ?? "none"
        return "\(aspectRaw)|\(size)|\(showStats)|\(showEndpoints)|\(darkMap)|\(contentVersion)"
    }

    private var ratio: CGFloat { CGFloat(frameSpec.widthPx) / CGFloat(frameSpec.heightPx) }

    /// The whole sheet, as laid out: from outside the action bar, so a status
    /// line appearing in the bar does not resize the picture.
    @State private var sheetSize = CGSize(width: 390, height: 700)
    /// The sheet's own controller and window. The presentation reads the
    /// window's size from it at the moment UIKit lays the sheet out, rather
    /// than a size handed down before the turn (see MapImagePresentationSizing).
    @State private var host = SheetHost()

    private var previewSize: CGSize {
        MapImagePreviewFrame.size(ratio: ratio, sheet: sheetSize, heightShare: sizeClass == .regular ? 0.7 : 0.48)
    }

    /// From the sheet's real width: where the system keeps a narrow sheet
    /// (portrait, iOS 17), this stays the one familiar column.
    private var twoColumns: Bool { sheetSize.width >= MapImagePreviewFrame.twoColumnMinWidth }

    private var previewBox: some View {
        Color(.tertiarySystemFill)
            .overlay { previewView }
            .clipShape(RoundedRectangle(cornerRadius: Design.controlRadius))
    }

    private var sizeCaption: some View {
        Text(spec.map { L.f("map_image_size", $0.widthPx, $0.heightPx, format.label) } ?? " ")
            .font(.footnote)
            .foregroundStyle(.secondary)
            .monospacedDigit()
    }

    /// The left column of a wide sheet: all the room there is, at the
    /// picture's own shape, whichever aspect ratio is picked.
    /// The picture and its size caption stay together, centred as one: a
    /// 16:9 picture no longer floats mid-pane with its caption at the bottom.
    private var previewPane: some View {
        GeometryReader { geo in
            let room = MapImagePreviewFrame.paneFit(ratio: ratio, pane: geo.size)
            VStack(spacing: MapImagePreviewFrame.captionSpacing) {
                previewBox
                    .frame(width: room.width, height: room.height)
                sizeCaption
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .padding(20)
        .background(Color(.systemGroupedBackground))
    }

    var body: some View {
        NavigationStack {
            HStack(spacing: 0) {
                if twoColumns {
                    previewPane
                    Divider().ignoresSafeArea(.container, edges: .bottom)
                }
                Form {
                    if !twoColumns {
                        Section {
                            VStack(spacing: 6) {
                                previewBox
                                    .frame(width: previewSize.width, height: previewSize.height)
                                sizeCaption
                            }
                            .frame(maxWidth: .infinity)
                            .listRowInsets(EdgeInsets())
                            .listRowBackground(Color.clear)
                        }
                    }
                    Section {
                        Picker(L.s("map_image_aspect"), selection: aspectBinding) {
                            ForEach(MapImageAspect.allCases) { Text(L.s($0.labelKey)).tag($0.rawValue) }
                            Text(L.s("map_image_aspect_custom")).tag(Self.customTag)
                        }
                        if custom {
                            customSizeFields
                        } else {
                            // A custom size is its own resolution.
                            Picker(L.s("map_image_resolution"), selection: $resolutionRaw) {
                                Text(L.s("map_image_res_standard")).tag(MapImageResolution.standard.rawValue)
                                Text(L.s("map_image_res_high")).tag(MapImageResolution.high.rawValue)
                            }
                        }
                        Picker(L.s("map_image_format"), selection: $formatRaw) {
                            ForEach(MapImageFormat.allCases) { Text($0.label).tag($0.rawValue) }
                        }
                        Toggle(L.s("map_image_show_stats"), isOn: $showStats)
                        Toggle(L.s("map_image_show_endpoints"), isOn: $showEndpoints)
                        if showsColorByDay {
                            Toggle(L.s("map_color_by_day"), isOn: $colorByDay)
                                .accessibilityIdentifier("mapImageColorByDay")
                        }
                        Toggle(L.s("map_image_dark_map"), isOn: darkMapBinding)
                            .accessibilityIdentifier("mapImageDarkMap")
                    } footer: {
                        VStack(alignment: .leading, spacing: 6) {
                            if let note = customNote {
                                Text(note.text).foregroundStyle(note.error ? .red : .secondary)
                            }
                            if showStats {
                                Text(L.s("map_image_distance_note"))
                            }
                        }
                    }
                }
                .frame(width: twoColumns ? MapImagePreviewFrame.controlsWidth : nil)
                .listSectionSpacing(.compact)
                .contentMargins(.top, 8, for: .scrollContent)
                // Under the settings: never on top of them, and in both layouts.
                .safeAreaInset(edge: .bottom) { actionBar }
            }
            .navigationTitle(L.s("map_image_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("date_dialog_cancel")) { dismiss() }
                }
            }
            .task(id: contentKey) {
                let loaded = await store.mapImageContent(colorByDay: showsColorByDay ? colorByDay : nil)
                guard !Task.isCancelled else { return }
                content = loaded
                contentVersion += 1
            }
            .task(id: previewKey) {
                await renderPreview()
            }
        }
        .onGeometryChange(for: CGSize.self, of: { $0.size }) { size in
            sheetSize = size
            // Also from here: opened from the Export sheet, [wide] may not
            // reach this sheet on a turn, but its own size always changes.
            // After this layout pass, not inside it.
            if #available(iOS 18, *) {
                let host = host, wide = wide
                Task { @MainActor in host.relayout(wide: wide, force: false) }
            }
        }
        .background(SheetHostProbe(host: host))
        .modifier(MapImageSheetSizing(wide: wide, host: host))
        // The window changed shape (a turn, Split View, Stage Manager): lay
        // the presentation out again, so it asks for its size again and grows
        // back as well as shrinks.
        .onChange(of: wide) { _, new in
            if #available(iOS 18, *) {
                let host = host
                Task { @MainActor in host.relayout(wide: new, force: true) }
            }
        }
    }

    private var failedToDraw: Bool { content?.line.isEmpty ?? false }

    /// Save first and largest; always on screen, whatever the Form's scroll.
    private var actionBar: some View {
        VStack(spacing: 8) {
            if let busy {
                HStack(spacing: 6) {
                    ProgressView()
                    Text(busy)
                }
                .font(.footnote)
            } else if let message {
                Text(message).font(.footnote).foregroundStyle(failed ? .red : .green)
            }
            // Side by side where the words fit, Save on top where they do not.
            // Side by side, Share keeps its own width and Save takes the rest;
            // split in halves, "Сохранить изображение" was cut short in a bar
            // wide enough for both labels in full.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    shareButton(fill: false)
                    saveButton
                }
                VStack(spacing: 8) {
                    saveButton
                    shareButton(fill: true)
                }
            }
            .disabled(busy != nil || content == nil || failedToDraw || spec == nil)
        }
        .padding(.horizontal)
        .padding(.vertical, 10)
        .background(.bar)
    }

    private func shareButton(fill: Bool) -> some View {
        Button {
            Task { await deliver(share: true) }
        } label: {
            Label(L.s("map_image_share"), systemImage: "square.and.arrow.up")
                .lineLimit(1)
                .frame(maxWidth: fill ? .infinity : nil)
                .padding(.horizontal, fill ? 0 : 8)
        }
        .fixedSize(horizontal: !fill, vertical: false)
        .buttonStyle(.bordered)
        .controlSize(.large)
        .accessibilityIdentifier("mapImageShare")
    }

    private var saveButton: some View {
        Button {
            Task { await deliver(share: false) }
        } label: {
            Label(L.s("map_image_save"), systemImage: "square.and.arrow.down")
                .lineLimit(1)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.borderedProminent)
        .controlSize(.large)
        .accessibilityIdentifier("mapImageSave")
    }

    /// Picking Custom starts from the size on show, so it is one edit away.
    private var aspectBinding: Binding<String> {
        Binding(get: { aspectRaw }, set: { new in
            if new == Self.customTag, customWidth.isEmpty || customHeight.isEmpty {
                let from = spec ?? MapImageSpec(aspect: aspect)
                customWidth = String(from.widthPx)
                customHeight = String(from.heightPx)
            }
            aspectRaw = new
        })
    }

    private var customSizeFields: some View {
        HStack(spacing: 8) {
            sizeField(L.s("map_image_custom_width"), text: $customWidth)
            Text(verbatim: "\u{00D7}").foregroundStyle(.secondary)
            sizeField(L.s("map_image_custom_height"), text: $customHeight)
        }
    }

    private func sizeField(_ label: String, text: Binding<String>) -> some View {
        TextField(label, text: Binding(get: { text.wrappedValue }, set: { new in
            text.wrappedValue = String(new.filter { $0.isASCII && $0.isNumber }.prefix(5))
        }))
        .keyboardType(.numberPad)
        .multilineTextAlignment(.center)
        .monospacedDigit()
        .textFieldStyle(.roundedBorder)
        .foregroundStyle(customProblem == nil || customProblem == .missing ? Color.primary : Color.red)
        .accessibilityLabel(label)
    }

    /// Under the fields: the bounds when the typed size is outside them, or
    /// why this device cannot render it now.
    private var customNote: (text: String, error: Bool)? {
        guard custom else { return nil }
        // Each problem names the one rule it breaks: the full rule is only
        // the hint while a field is still empty.
        switch customProblem {
        case .missing:
            return (L.f("map_image_custom_range", MapImageSpec.customMinSide, MapImageSpec.customMaxSide,
                        MapImageSpec.customMaxRatio), false)
        case .outOfRange:
            return (L.f("map_image_custom_sides", MapImageSpec.customMinSide, MapImageSpec.customMaxSide), true)
        case .tooElongated:
            let w = Int(customWidth) ?? 0, h = Int(customHeight) ?? 0
            return (L.f("map_image_custom_ratio", MapImageSpec.customMaxRatio, customMaxLongSide(width: w, height: h)), true)
        case nil:
            break
        }
        if let customSpec, !mapImageFitsMemory(customSpec, available: os_proc_available_memory()) {
            return (L.s("map_image_custom_memory"), true)
        }
        return nil
    }

    /// The last picture only while it is the shape on screen: stretched into
    /// another aspect ratio it would show a picture that will not be saved.
    private func usable(_ image: UIImage) -> Bool {
        guard image.size.height > 0 else { return false }
        return abs(image.size.width / image.size.height - ratio) < 0.02
    }

    @ViewBuilder private var previewView: some View {
        if let content, content.line.isEmpty {
            Text(L.s("map_image_empty")).foregroundStyle(.secondary).multilineTextAlignment(.center).padding()
        } else if previewSpec == nil {
            Color.clear
        } else if let preview, usable(preview) {
            Image(uiImage: preview)
                .resizable()
                .scaledToFit()
                .opacity(rendering ? 0.55 : 1)
                .overlay {
                    if rendering { ProgressView() }
                }
                .accessibilityLabel(L.s("map_image_preview_description"))
                .accessibilityIdentifier(rendering ? "mapImagePreviewRendering" : "mapImagePreview")
        } else if renderFailed {
            Text(L.s("map_image_error")).foregroundStyle(.secondary).multilineTextAlignment(.center).padding()
        } else {
            VStack(spacing: 8) {
                ProgressView()
                Text(L.s("map_image_rendering")).font(.footnote).foregroundStyle(.secondary)
            }
        }
    }

    private func request(_ spec: MapImageSpec) -> MapImageRequest? {
        guard let content, !content.line.isEmpty else { return nil }
        return MapImageRequest(line: content.line, stats: content.stats, placeCount: content.placeCount,
                               spec: spec, showStats: showStats, showEndpoints: showEndpoints, darkMap: darkMap)
    }

    /// The preview is always the Standard image: High is the same picture.
    /// Waits a moment first, so flicking through the options renders once.
    private func renderPreview() async {
        guard content != nil else { return }
        renderID &+= 1
        let id = renderID
        rendering = true
        renderFailed = false
        defer { if id == renderID { rendering = false } }
        // Longer while typing a size, so a half-typed number is not rendered.
        try? await Task.sleep(for: .milliseconds(custom ? 700 : 180))
        guard !Task.isCancelled, let previewSpec, let request = request(previewSpec) else { return }
        do {
            let image = try await renderMapImage(request)
            guard !Task.isCancelled, id == renderID else { return }
            preview = image
        } catch {
            guard !Task.isCancelled, id == renderID else { return }
            preview = nil
            renderFailed = true
        }
    }

    private func deliver(share: Bool) async {
        guard let spec, let request = request(spec) else { return }
        message = nil
        failed = false
        if custom, !mapImageFitsMemory(spec, available: os_proc_available_memory()) {
            fail("map_image_custom_memory")
            return
        }
        busy = custom ? L.s("map_image_rendering_full")
            : resolution == .high ? L.s("map_image_rendering_high") : L.s("map_image_rendering")
        let image: UIImage
        do {
            image = try await renderMapImage(request)
        } catch {
            busy = nil
            fail(custom ? "map_image_custom_error" : resolution == .high ? "map_image_high_error" : "map_image_error")
            return
        }
        busy = L.s("map_image_saving")
        let name = MapImageText.filename(firstDay: content?.stats?.firstDay, lastDay: content?.stats?.lastDay,
                                         format: format)
        let format = self.format
        // In a folder of its own, cleared each time: straight in tmp, every
        // image saved or shared stayed there, several megabytes apiece. The
        // one just written stays until the next, as the share sheet may still
        // be handing it to another app after it closes.
        let written = await Task.detached(priority: .userInitiated) { () -> URL? in
            guard let data = encodeMapImage(image, format: format),
                  let dir = try? TimelineStore.freshTemporaryDirectory("MapImage") else { return nil }
            let url = dir.appendingPathComponent(name)
            return (try? data.write(to: url, options: .atomic)) != nil ? url : nil
        }.value
        busy = nil
        guard let url = written else {
            fail(share ? "map_image_share_error" : "map_image_save_error")
            return
        }
        FileActions.present(url: url, share: share) { done in
            if done && !share {
                message = L.s("map_image_saved")
            }
        }
    }

    private func fail(_ key: String) {
        failed = true
        message = L.s(key)
    }
}

/// How big the picture is shown: as wide as the Form's column, and no taller
/// than its share of the sheet, so the settings stay within reach on any phone.
enum MapImagePreviewFrame {
    /// The Form's margins on both sides together.
    static let sideMargins: CGFloat = 40
    /// A sheet at least this wide puts the picture beside the settings.
    static let twoColumnMinWidth: CGFloat = 760
    static let controlsWidth: CGFloat = 360

    static let captionSpacing: CGFloat = 10
    /// The footnote caption's line, with room for a larger text size.
    static let captionHeight: CGFloat = 28

    /// The picture's size in the wide sheet's preview pane: as large as the
    /// pane holds at the picture's own shape, with the caption below it.
    static func paneFit(ratio: CGFloat, pane: CGSize) -> CGSize {
        let height = max(0, pane.height - captionHeight - captionSpacing)
        let width = max(0, min(pane.width, height * ratio))
        return CGSize(width: width, height: ratio > 0 ? width / ratio : 0)
    }

    static func size(ratio: CGFloat, sheet: CGSize, heightShare: CGFloat) -> CGSize {
        let width = min(max(0, sheet.width - sideMargins), sheet.height * heightShare * ratio)
        return CGSize(width: width, height: width / ratio)
    }

    /// The sheet to ask for on a window wider than tall with room to spare;
    /// nil keeps the system's own, as upright and in narrow windows.
    static func wideSheet(window: CGSize, sizeClass: UserInterfaceSizeClass?) -> CGSize? {
        guard sizeClass == .regular, window.width >= 960, window.width > window.height else { return nil }
        return CGSize(width: min(1080, window.width - 96), height: min(860, window.height - 48))
    }
}

/// Asks for a wide sheet on a wide window. Always the same modifier, so a turn
/// of the iPad resizes the sheet instead of rebuilding what is inside it. iOS
/// 17 has no way to ask: there the sheet stays the system's, in one column.
struct MapImageSheetSizing: ViewModifier {
    let wide: CGSize?
    let host: SheetHost
    /// The least height to ask for where the sheet is not the wide one; nil
    /// leaves it to the system.
    var uprightHeight: CGFloat?

    func body(content: Content) -> some View {
        if #available(iOS 18, *) {
            content.presentationSizing(MapImagePresentationSizing(wide: wide, host: host, uprightHeight: uprightHeight))
        } else {
            content
        }
    }
}

/// The size is decided when UIKit lays the presentation out, from the window
/// the sheet is in at that moment.
///
/// Why not from [wide] alone: [wide] comes from the page's size, which reaches
/// the sheet only after UIKit has laid the presentation out for the new
/// orientation. Turned upright, the stale landscape size was clamped to the
/// narrower window, so that half looked right. Turned back, the stale upright
/// answer (nil: the system's form sheet) was used, and [wide] arriving a
/// moment later changed nothing, because a new value does not by itself lay
/// the presentation out again: the sheet stayed upright-sized in a landscape
/// window. Passing [wide] on 0.6 s later (the earlier attempt) only made the
/// late value later.
@available(iOS 18, *)
private struct MapImagePresentationSizing: PresentationSizing {
    /// Used until the sheet is in a window: the size its page asked for.
    let wide: CGSize?
    let host: SheetHost
    let uprightHeight: CGFloat?

    func proposedSize(for root: PresentationSizingRoot, context: PresentationSizingContext) -> ProposedViewSize {
        if let size = currentWide { return ProposedViewSize(size) }
        var size = AutomaticPresentationSizing.automatic.proposedSize(for: root, context: context)
        if let uprightHeight { size.height = max(size.height ?? 0, uprightHeight) }
        return size
    }

    private var currentWide: CGSize? {
        guard Thread.isMainThread else { return wide }
        let host = self.host
        let live: CGSize?? = MainActor.assumeIsolated { host.liveWide }
        return live ?? wide
    }
}

/// The controller UIKit presents the sheet in, and so its window. Filled in by
/// SheetHostProbe from inside the sheet; only touched on the main thread.
final class SheetHost: @unchecked Sendable {
    private weak var controller: UIViewController?
    /// Whether [relayout] had to set the controller's preferredContentSize.
    private var sizedByHand = false
    /// The wide size an unforced [relayout] last tried for, so a sheet that
    /// cannot grow is not laid out again on every change of its size.
    private var lastTried: CGSize?

    @MainActor func attach(_ controller: UIViewController) {
        self.controller = controller
    }

    /// The wide sheet for the window as it is now: .some(nil) for a window
    /// that keeps the system's sheet, nil while there is no window yet.
    @MainActor var liveWide: CGSize?? {
        guard let window = controller?.view.window else { return nil }
        let sizeClass = UserInterfaceSizeClass(window.traitCollection.horizontalSizeClass)
        return .some(MapImagePreviewFrame.wideSheet(window: window.bounds.size, sizeClass: sizeClass))
    }

    /// Lays the presentation out again, so it asks MapImagePresentationSizing
    /// for its size now that the window has its new shape. If the sheet still
    /// does not take the wide size, asks for it the way a UIKit form sheet
    /// has always been sized: its controller's preferredContentSize.
    /// Unforced, it does so only while the sheet is narrower than the window
    /// calls for, once per size.
    @MainActor func relayout(wide: CGSize?, force: Bool) {
        guard let sheet = controller, sheet.presentingViewController != nil else { return }
        let target: CGSize? = liveWide ?? wide
        if !force {
            guard let target, sheet.view.bounds.width + 1 < target.width, target != lastTried else { return }
        }
        lastTried = target
        if let container = sheet.presentationController?.containerView {
            container.setNeedsLayout()
            container.layoutIfNeeded()
        }
        sheet.view.setNeedsLayout()
        sheet.view.layoutIfNeeded()
        if let target, sheet.view.bounds.width + 1 < target.width {
            sizedByHand = true
            sheet.preferredContentSize = target
        } else if target == nil, sizedByHand {
            sizedByHand = false
            sheet.preferredContentSize = .zero
        }
    }
}

/// Finds the controller the sheet is presented in and hands it to [host].
struct SheetHostProbe: UIViewControllerRepresentable {
    let host: SheetHost

    func makeUIViewController(context: Context) -> ProbeController {
        ProbeController(host: host)
    }

    func updateUIViewController(_ controller: ProbeController, context: Context) {
        controller.attach()
    }

    final class ProbeController: UIViewController {
        private let host: SheetHost

        init(host: SheetHost) {
            self.host = host
            super.init(nibName: nil, bundle: nil)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

        override func loadView() {
            let view = UIView()
            view.isUserInteractionEnabled = false
            view.backgroundColor = .clear
            self.view = view
        }

        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            attach()
        }

        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            attach()
        }

        /// The outermost controller above this one: the one UIKit presented.
        func attach() {
            var responder: UIResponder? = view.superview
            while let r = responder, !(r is UIViewController) { responder = r.next }
            var sheet: UIViewController? = (responder as? UIViewController) ?? parent
            while let up = sheet?.parent { sheet = up }
            if let sheet, sheet !== self { host.attach(sheet) }
        }
    }
}

/// The share sheet or the Files save dialog for one file, from UIKit, on top
/// of whatever is showing.
enum FileActions {
    static func present(url: URL, share: Bool, done: @escaping (Bool) -> Void) {
        guard let host = UIApplication.shared.topViewController else {
            done(false)
            return
        }
        if share {
            let vc = UIActivityViewController(activityItems: [url], applicationActivities: nil)
            vc.completionWithItemsHandler = { _, completed, _, _ in done(completed) }
            if let popover = vc.popoverPresentationController {
                popover.sourceView = host.view
                popover.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 0, height: 0)
                popover.permittedArrowDirections = []
            }
            host.present(vc, animated: true)
        } else {
            let picker = UIDocumentPickerViewController(forExporting: [url], asCopy: true)
            let delegate = PickerDelegate(done: done)
            picker.delegate = delegate
            objc_setAssociatedObject(picker, &PickerDelegate.key, delegate, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
            host.present(picker, animated: true)
        }
    }

    private final class PickerDelegate: NSObject, UIDocumentPickerDelegate {
        nonisolated(unsafe) static var key: UInt8 = 0
        private let done: (Bool) -> Void

        init(done: @escaping (Bool) -> Void) {
            self.done = done
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            done(!urls.isEmpty)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            done(false)
        }
    }
}
