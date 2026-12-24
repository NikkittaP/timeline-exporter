import SwiftUI

extension FilmLook {
    /// The style's own colour, for the light around its preview.
    var glow: Color {
        switch self {
        case .night: Color(hex: "#B0509A")
        case .poster: Color(hex: "#FFB52E")
        case .passport: Color(hex: "#6C78C8")
        }
    }
}

/// A globe on the horizon with a flight over it, in the manner of a style.
struct FilmMiniature: View {
    let look: FilmLook

    var body: some View {
        Canvas { gc, size in
            let w = size.width, h = size.height
            let r = w * 0.62
            let globe = CGPoint(x: w / 2, y: h * 0.5 + r)
            func disc(_ radius: CGFloat, at center: CGPoint) -> Path {
                Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
            }
            func color(_ hex: String) -> GraphicsContext.Shading { .color(Color(hex: hex)) }
            var flight = Path()
            flight.move(to: CGPoint(x: w * 0.22, y: h * 0.74))
            flight.addQuadCurve(to: CGPoint(x: w * 0.8, y: h * 0.74), control: CGPoint(x: w * 0.5, y: h * 0.02))
            let thin = StrokeStyle(lineWidth: 1.5, lineCap: .round)
            let all = Path(CGRect(origin: .zero, size: size))
            switch look {
            case .night:
                gc.fill(all, with: color("#070A1E"))
                gc.fill(disc(r + 5, at: globe), with: .color(Color(hex: "#FF7FA8").opacity(0.35)))
                gc.fill(disc(r + 1, at: globe), with: color("#FF9DB8"))
                gc.fill(disc(r, at: globe), with: .linearGradient(
                    Gradient(colors: [Color(hex: "#5B2E78"), Color(hex: "#17173F")]),
                    startPoint: CGPoint(x: 0, y: h * 0.5), endPoint: CGPoint(x: 0, y: h)))
                gc.stroke(flight, with: .color(.white), style: thin)
            case .poster:
                gc.fill(all, with: color("#FFC21F"))
                gc.fill(disc(r, at: globe), with: color("#2036C0"))
                gc.fill(disc(r * 0.3, at: CGPoint(x: w * 0.56, y: h * 0.92)), with: color("#FF6B57"))
                gc.stroke(flight, with: color("#10144A"), style: StrokeStyle(lineWidth: 3, lineCap: .round))
            case .passport:
                gc.fill(all, with: color("#F8E7EE"))
                for i in 0..<6 {
                    gc.stroke(disc(r - CGFloat(i) * 4, at: globe), with: .color(Color(hex: "#5A6FA8").opacity(0.55)), lineWidth: 1)
                }
                gc.stroke(flight, with: color("#C01838"), style: thin)
                gc.translateBy(x: w * 0.7, y: h * 0.12)
                gc.rotate(by: .degrees(-12))
                gc.stroke(Path(roundedRect: CGRect(x: 0, y: 0, width: w * 0.22, height: h * 0.24), cornerRadius: 2),
                          with: color("#5B3A92"), lineWidth: 1.5)
            }
        }
        .accessibilityHidden(true)
    }
}

/// The picture of the way in: a globe in the app's own blue with the first
/// pink of the video on its edge.
struct FilmThumbnail: View {
    var body: some View {
        Canvas { gc, size in
            let w = size.width, h = size.height
            let r = w * 0.8
            let globe = Path(ellipseIn: CGRect(x: w / 2 - r, y: h * 0.52, width: r * 2, height: r * 2))
            gc.fill(globe, with: .linearGradient(Gradient(colors: [.accentColor, Color(hex: "#C05A9A")]),
                                                 startPoint: .zero, endPoint: CGPoint(x: w, y: 0)))
            var flight = Path()
            flight.move(to: CGPoint(x: w * 0.2, y: h * 0.68))
            flight.addQuadCurve(to: CGPoint(x: w * 0.8, y: h * 0.68), control: CGPoint(x: w * 0.5, y: 0))
            gc.stroke(flight, with: .color(.primary), style: StrokeStyle(lineWidth: 2, lineCap: .round))
        }
        .background(
            LinearGradient(colors: [Color.accentColor.opacity(0.20), Color.accentColor.opacity(0.07)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityHidden(true)
    }
}

/// Tells that there is such a thing as a trip video, in the middle of the
/// first screen with a file. Gone for good once followed or closed.
struct FilmCard: View {
    static let seenKey = "film.seen"
    @Environment(\.openFilm) private var openFilm
    let onClose: () -> Void

    var body: some View {
        HStack(spacing: 4) {
            Button { openFilm(.all) } label: {
                HStack(spacing: 12) {
                    FilmThumbnail().frame(width: 48, height: 48)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.s("film_title")).font(.headline)
                        Text(L.s("film_entry_hint"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("filmCard")
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(width: Design.minTarget, height: Design.minTarget)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.s("preview_close"))
            .accessibilityIdentifier("filmCardClose")
        }
        .padding(.leading, 10)
        .padding(.vertical, 8)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: Design.cardRadius, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: Design.cardRadius, style: .continuous)
                .strokeBorder(Color.accentColor.opacity(0.35), lineWidth: 1)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 10)
        .frame(maxWidth: ReadableColumn.maxWidth)
        .frame(maxWidth: .infinity)
    }
}

extension EnvironmentValues {
    /// Opens the trip video screen on a subject, from wherever a trip is shown.
    @Entry var openFilm: (FilmSubject) -> Void = { _ in }
}
