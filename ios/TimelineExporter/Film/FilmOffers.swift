import Foundation

/// What a trip video can be about.
enum FilmSubject: Hashable, Identifiable {
    case trip(Int64)
    /// The trips ticked for the export.
    case marked
    case all
    case year(Int)

    var id: Self { self }
}

/// One choice of the trip video screen, with its trips.
struct FilmChoice: Identifiable, Equatable {
    let subject: FilmSubject
    let label: String
    let trips: [TripItem]
    var id: FilmSubject { subject }

    /// Everything there is to choose from, in the order shown. [trips] are the
    /// listed ones, newest first; [trip] is the one the screen was opened on.
    static func offers(trips: [TripItem], marked: [TripItem], trip: Int64?) -> [FilmChoice] {
        let years = TripYear.group(trips)
        var offers: [FilmChoice] = []
        if let trip = trips.first(where: { $0.key == trip }) {
            offers.append(FilmChoice(subject: .trip(trip.key), label: L.s("film_subject_trip"), trips: [trip]))
        }
        if !marked.isEmpty, marked.count < trips.count {
            offers.append(FilmChoice(subject: .marked, label: L.s("film_subject_marked"), trips: marked))
        }
        if years.count > 1 {
            offers.append(FilmChoice(subject: .all, label: L.s("film_subject_all"), trips: trips))
        }
        return offers + years.map {
            FilmChoice(subject: .year($0.year), label: $0.year.formatted(.number.grouping(.never)), trips: $0.trips)
        }
    }

    /// "trip-video-2025.mp4". Latin and plain, whatever the language: it
    /// travels between apps.
    var fileName: String {
        let years = TripYear.group(trips).map(\.year)
        guard let first = years.min(), let last = years.max() else { return "trip-video.mp4" }
        return "trip-video-" + (first == last ? "\(first)" : "\(first)-\(last)") + ".mp4"
    }
}
