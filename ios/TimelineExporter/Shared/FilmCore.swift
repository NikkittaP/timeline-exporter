import Foundation
import Shared
import UIKit

// The trip video's side of the Kotlin core, as TimelineCore.swift is for the
// rest: planning, playing and recording live in the shared module
// (io.github.nikkittap.timelineexporter.film), Swift above sees Swift types.

/// The looks a trip video can have, in the order the app offers them.
enum FilmLook: String, CaseIterable, Identifiable {
    case night, poster, passport

    var id: String { rawValue }

    fileprivate var core: FilmStyle {
        switch self {
        case .night: .night
        case .poster: .poster
        case .passport: .passport
        }
    }

    var title: String { L.s("film_\(rawValue)") }
}

/// The shape of a trip video and where it keeps its words: upright with the
/// words over the whole picture, upright with them clear of the buttons and
/// captions of social networks, or wide for a computer and a television.
enum FilmFraming: CaseIterable {
    case full, social, wide

    fileprivate var core: FilmLayout {
        switch self {
        case .full: .full
        case .social: .social
        case .wide: .wide
        }
    }

    /// Width to height.
    var ratio: CGFloat { CGFloat(core.across / core.down) }

    /// What the words keep to in a social video, as parts of the picture's
    /// width and height.
    static let zone: CGRect = {
        let zone = SafeZone.shared
        let (width, height) = (CGFloat(zone.WIDTH), CGFloat(zone.HEIGHT))
        return CGRect(x: CGFloat(zone.LEFT) / width, y: CGFloat(zone.TOP) / height,
                      width: CGFloat(zone.RIGHT - zone.LEFT) / width, height: CGFloat(zone.BOTTOM - zone.TOP) / height)
    }()
}

/// The short sides a video is recorded with.
enum FilmSide {
    static let hd = 1080
    static let uhd = 2160
}

/// A planned video. Can be played and recorded any number of times, from any
/// thread.
final class CoreFilm: @unchecked Sendable {
    fileprivate let ready: ReadyFilm

    let framing: FilmFraming

    let seconds: Double
    /// The moment to show while nothing plays.
    let poster: Double
    /// Trips with a scene of their own, out of [tripCount].
    let sceneCount: Int
    let tripCount: Int

    fileprivate init(_ ready: ReadyFilm, _ framing: FilmFraming) {
        self.ready = ready
        self.framing = framing
        seconds = Double(ready.seconds)
        poster = Double(ready.poster)
        sceneCount = Int(ready.sceneCount)
        tripCount = Int(ready.tripCount)
    }

    /// What an MP4 with this short side weighs at most.
    func bytes(side: Int) -> Int64 { ready.size(side: Int32(side)) }

    /// Records the MP4 on the calling thread, which must not be the main one
    /// nor one of Swift concurrency's: it takes minutes. [step] gets the
    /// finished part and returns false to stop. Leaves no unfinished file.
    func record(to url: URL, side: Int, step: @escaping (Double) -> Bool) -> FilmOutcome {
        Self.outcome(FilmRecorder.shared.record(film: ready, path: url.path, side: Int32(side)) { part in
            KotlinBoolean(bool: step(part.doubleValue))
        })
    }

    /// The same, cut short, for tests. [plain] reads the pictures
    /// the way every driver can, as after a refusal of the quick one.
    func record(to url: URL, side: Int, frames: Int, plain: Bool = false, step: @escaping (Double) -> Bool) -> FilmOutcome {
        Self.outcome(FilmRecorder.shared.record(film: ready, path: url.path, side: Int32(side), most: Int32(frames),
                                                 plain: plain) { part in
            KotlinBoolean(bool: step(part.doubleValue))
        })
    }

    private static func outcome(_ end: FilmEnd) -> FilmOutcome {
        if end.whole { return .whole }
        if end.stopped { return .stopped }
        return .failed(end.failure ?? "?")
    }

    /// Single frames, for tests and to look at a design.
    func stills(side: Int, at times: [Double]) throws -> [UIImage] {
        try FilmRecorder.shared.stills(film: ready, side: Int32(side), times: times.map { KotlinFloat(float: Float($0)) })
    }
}

enum FilmOutcome: Equatable {
    case whole
    case stopped
    case failed(String)
}

enum FilmPlanning {
    case ready(CoreFilm)
    /// The trips have no route in the file.
    case nothing
    case failed(String)
}

/// Plans videos; keeps the names of the towns and the last plan, so another
/// style comes at once. The calls run one after another, off the main thread.
actor FilmStudioCore {
    private let studio: FilmStudio?

    init(bundle: Bundle = .main) {
        if let film = bundle.url(forResource: "film", withExtension: nil),
           let fonts = bundle.url(forResource: "FilmFonts", withExtension: nil) {
            studio = FilmStudio(folder: film.path, fonts: fonts.path)
        } else {
            studio = nil
        }
    }

    func plan(_ timeline: CoreTimeline, keys: [Int64], allYears: Bool, hideHome: Bool, look: FilmLook,
              framing: FilmFraming = .full) -> FilmPlanning {
        guard let studio else { return .failed("The film's files are not in the app") }
        let language = Bundle.main.preferredLocalizations.first ?? "en"
        let offer = studio.plan(session: timeline.session, keys: CoreTimeline.longArray(keys), allYears: allYears,
                                hideHome: hideHome, secret: Self.secret, style: look.core, layout: framing.core,
                                language: language,
                                texts: AppFilmTexts(single: keys.count == 1, language: language))
        if let film = offer.film { return .ready(CoreFilm(film, framing)) }
        return offer.failure.map(FilmPlanning.failed) ?? .nothing
    }

    /// Shifts the circles that hide the home. Drawn once and kept: circles
    /// moved anew for every video would point at the home by their overlap.
    private static let secret: Int64 = {
        let key = "film.secret"
        if let kept = UserDefaults.standard.object(forKey: key) as? NSNumber { return kept.int64Value }
        let new = Int64.random(in: .min ... .max)
        UserDefaults.standard.set(NSNumber(value: new), forKey: key)
        return new
    }()
}

/// What a video says, from the app's own translations. Asked from the threads
/// that draw.
private final class AppFilmTexts: NSObject, FilmTexts {
    let title: String
    let untitled = L.s("film_untitled")
    let world = L.s("film_world")
    let rightToLeft: Bool
    private let locale: Locale

    init(single: Bool, language: String) {
        title = L.s(single ? "film_opening_one" : "film_opening")
        locale = Locale(identifier: language)
        rightToLeft = Locale.Language(identifier: language).characterDirection == .rightToLeft
    }

    func number(km: Int64) -> String { Fmt.grouped(Int(km)) }
    func distance(km: Int64) -> String { L.f("map_scale_km", number(km: km)) }

    func dates(from: Int64, to: Int64) -> String {
        // One line and no line breaks here, so plain spaces are just as good,
        // and the video's typefaces have no others.
        Fmt.dayRange(CoreTimeline.localDay(from), CoreTimeline.localDay(to))
            .replacing(/[\u{a0}\u{2009}\u{202f}]/, with: " ")
    }

    func ground(days: Int32) -> String { L.plural("film_ground", Int(days)) }

    func totals(trips: Int32, days: Int32) -> String {
        L.f("film_totals", L.plural("trips_count", Int(trips)), self.days(days: days))
    }

    func days(days: Int32) -> String { L.plural("map_day_count", Int(days)) }

    func years(first: Int32, last: Int32) -> String {
        func plain(_ year: Int32) -> String { Int(year).formatted(.number.grouping(.never)) }
        return first == last ? plain(first) : plain(first) + "–" + plain(last)
    }

    func upper(text: String) -> String { text.uppercased(with: locale) }
}

/// Plays a video live in [view]. Main thread only. [quit] when the view goes
/// away, or the video plays on unseen.
@MainActor
final class CoreFilmPlayer {
    private let player: FilmPlayer
    var view: UIView { player.view }

    init(_ film: CoreFilm, at time: Double, playing: Bool,
         onTime: @escaping (Double) -> Void, onFail: @escaping (String) -> Void) {
        player = FilmPlayer(film: film.ready, time: Float(time), playing: playing,
                            onTime: { onTime($0.doubleValue) }, onFail: { onFail($0) })
    }

    func play(_ on: Bool) { player.play(on: on) }
    func seek(_ time: Double) { player.seek(to: Float(time)) }

    /// Draws the picture again after the app was away.
    func refresh() { player.refresh() }
    func quit() { player.quit() }

    /// Quits and gives the picture shown last.
    func freeze(_ picture: @escaping (UIImage?) -> Void) { player.freeze(onPicture: picture) }
}
