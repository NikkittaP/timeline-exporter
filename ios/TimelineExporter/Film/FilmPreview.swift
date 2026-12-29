import SwiftUI

/// The preview's place, in the shape of the video: the video playing, or what stands in its way.
struct FilmPreview: View {
    let model: FilmModel
    /// The one chosen. While it is planned, the old video keeps its own shape.
    let framing: FilmFraming
    /// Kept by the page: planning another style must not start a paused video.
    @Binding var playing: Bool

    var body: some View {
        ZStack {
            Color(.tertiarySystemFill)
            if case .recording(let part) = model.output {
                recording(part)
            } else {
                switch model.preview {
                case .ready(let film, let id): FilmScreen(film: film, model: model, playing: $playing).id(id)
                case .preparing: ProgressView()
                case .nothing: note("film_empty")
                case .failed: note("film_preview_error")
                }
            }
        }
        .aspectRatio((model.film?.framing ?? framing).ratio, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        // The slider under the picture runs as the video does, left to right.
        .environment(\.layoutDirection, .leftToRight)
    }

    private func note(_ key: String) -> some View {
        Text(L.s(key))
            .font(.callout)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .padding()
    }

    /// The recording has the graphics chip to itself: a still, dimmed.
    private func recording(_ part: Double) -> some View {
        ZStack {
            if let picture = model.picture {
                Image(uiImage: picture).resizable().scaledToFill()
            }
            Color.black.opacity(0.45)
            Circle().stroke(.white.opacity(0.3), lineWidth: 4).frame(width: 44, height: 44)
            Circle().trim(from: 0, to: part)
                .stroke(.white, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                .rotationEffect(.degrees(-90))
                .frame(width: 44, height: 44)
                .animation(.linear(duration: 0.3), value: part)
        }
        .accessibilityHidden(true)
    }
}

/// The moment on show. Its own object, so thirty changes a second redraw only
/// what reads them: the slider of a paused video.
@MainActor
@Observable
private final class FilmClock {
    var time = 0.0
    var started = false
    var failed = false
}

private struct FilmScreen: View {
    let film: CoreFilm
    let model: FilmModel
    @Binding var playing: Bool
    @State private var clock = FilmClock()
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ZStack {
            if clock.failed {
                Text(L.s("film_preview_error")).multilineTextAlignment(.center).padding()
            } else {
                FilmPlayerView(film: film, model: model, clock: clock, from: playing ? 0 : film.poster,
                               running: playing && phase != .background, phase: phase)
                // Over the picture and not in it, so no recording can have them.
                if film.framing == .social { FilmGuides() }
                Button { playing.toggle() } label: {
                    ZStack {
                        Color.clear
                        if !clock.started {
                            ProgressView()
                        } else if !playing {
                            Image(systemName: "play.fill")
                                .font(.title2)
                                .foregroundStyle(.white)
                                .frame(width: 56, height: 56)
                                .background(.black.opacity(0.5), in: Circle())
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.s(playing ? "film_pause" : "film_play"))
                .accessibilityIdentifier(clock.started ? "filmPreview" : "filmPreviewStarting")
                if clock.started, !playing {
                    VStack {
                        Spacer()
                        Slider(value: Binding(get: { clock.time }, set: {
                            clock.time = $0
                            model.player?.seek($0)
                        }), in: 0...film.seconds)
                            .tint(.white)
                            .padding(.horizontal, 16)
                            .padding(.bottom, 8)
                            .shadow(color: .black.opacity(0.35), radius: 3)
                            .accessibilityLabel(L.s("film_title"))
                    }
                }
            }
        }
    }
}

/// The borders of the part that social networks leave free: white over a
/// shadow, to be seen on every style.
private struct FilmGuides: View {
    var body: some View {
        GeometryReader { geo in
            let zone = FilmFraming.zone
            let border = Path(roundedRect: CGRect(x: zone.minX * geo.size.width, y: zone.minY * geo.size.height,
                                                  width: zone.width * geo.size.width, height: zone.height * geo.size.height),
                              cornerRadius: 4)
            border.stroke(.black.opacity(0.35), style: StrokeStyle(lineWidth: 3, dash: [6, 4]))
            border.stroke(.white.opacity(0.9), style: StrokeStyle(lineWidth: 1.5, dash: [6, 4]))
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct FilmPlayerView: UIViewRepresentable {
    let film: CoreFilm
    let model: FilmModel
    let clock: FilmClock
    let from: Double
    let running: Bool
    let phase: ScenePhase

    @MainActor final class Coordinator {
        var player: CoreFilmPlayer?
        var running = false
        var phase = ScenePhase.active
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let clock = clock
        // One plays at a time, and SwiftUI may keep the old view for a while:
        // left alone, its player would hold up this one for good.
        model.player?.quit()
        let player = CoreFilmPlayer(film, at: from, playing: running, onTime: { time in
            clock.time = time
            if !clock.started { clock.started = true }
        }, onFail: { message in
            NSLog("The trip video's preview failed: %@", message)
            clock.failed = true
        })
        context.coordinator.player = player
        context.coordinator.running = running
        context.coordinator.phase = phase
        model.player = player
        return player.view
    }

    func updateUIView(_ view: UIView, context: Context) {
        let was = context.coordinator
        if was.running != running { was.player?.play(running) }
        if was.phase != phase, phase == .active { was.player?.refresh() }
        was.running = running
        was.phase = phase
    }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) {
        coordinator.player?.quit()
        coordinator.player = nil
    }
}
