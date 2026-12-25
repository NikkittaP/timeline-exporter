import SwiftUI

/// How the video turned out, over the buttons: a mark that lands with a small
/// bounce, what happened in large letters, and a line about it.
struct FilmResultCard: View {
    enum Kind: Equatable {
        case ready, saved, failed

        var symbol: String {
            switch self {
            case .ready: "film.fill"
            case .saved: "checkmark"
            case .failed: "exclamationmark"
            }
        }

        var color: Color {
            switch self {
            case .ready: .accentColor
            case .saved: .green
            case .failed: .red
            }
        }
    }

    let kind: Kind
    let title: String
    let detail: String?
    /// Opens the app's page in Settings, when that is the way out.
    let openSettings: (() -> Void)?

    @Environment(\.accessibilityReduceMotion) private var still
    @State private var landed = false

    init(kind: Kind, title: String, detail: String? = nil, openSettings: (() -> Void)? = nil) {
        self.kind = kind
        self.title = title
        self.detail = detail
        self.openSettings = openSettings
    }

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: kind.symbol)
                .font(.system(size: 21, weight: .bold))
                .foregroundStyle(.white)
                .contentTransition(.symbolEffect(.replace))
                .frame(width: 48, height: 48)
                .background(kind.color.gradient, in: Circle())
                .shadow(color: kind.color.opacity(0.35), radius: 8, y: 3)
                .scaleEffect(landed || still ? 1 : 0.4)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                // A failure is a sentence, and a title of three lines shouts.
                Text(title)
                    .font(kind == .failed ? .subheadline.weight(.semibold) : .title3.weight(.bold))
                    .fixedSize(horizontal: false, vertical: true)
                if let detail {
                    Text(detail)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("filmResult")
            if let openSettings {
                Button(action: openSettings) {
                    Image(systemName: "gear")
                        .font(.title3)
                        .frame(width: Design.minTarget, height: Design.minTarget)
                }
                .accessibilityLabel(L.s("ios_open_settings"))
            }
        }
        .padding(14)
        .background {
            let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
            shape.fill(Color(.secondarySystemGroupedBackground))
                .overlay { shape.fill(kind.color.opacity(0.10)) }
                .overlay { shape.strokeBorder(kind.color.opacity(0.35), lineWidth: 1) }
        }
        .animation(still ? nil : .snappy, value: kind)
        .modifier(ResultFeedback(kind: kind))
        .onAppear {
            withAnimation(.spring(duration: 0.5, bounce: 0.5)) { landed = true }
            AccessibilityNotification.Announcement(title).post()
        }
        .onChange(of: title) { _, new in AccessibilityNotification.Announcement(new).post() }
    }
}

/// Felt when the card comes, and again when it changes.
private struct ResultFeedback: ViewModifier {
    let kind: FilmResultCard.Kind
    @State private var felt: FilmResultCard.Kind?

    func body(content: Content) -> some View {
        content
            .onAppear { felt = kind }
            .onChange(of: kind) { _, new in felt = new }
            .sensoryFeedback(trigger: felt) { _, new in
                switch new {
                case .ready, .saved: .success
                case .failed: .error
                case nil: nil
                }
            }
    }
}
