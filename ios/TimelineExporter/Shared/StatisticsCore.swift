import Foundation
import Shared

/// What one tile and the chart are about.
enum StatChoice: String, CaseIterable, Identifiable {
    case distance, days, trips, places

    var id: String { rawValue }

    fileprivate var core: StatMetric {
        switch self {
        case .distance: .distance
        case .days: .days
        case .trips: .trips
        case .places: .places
        }
    }
}

/// One month, one year (month 0), or all of the data (year 0 too).
struct StatPeriod: Identifiable, Equatable {
    private let core: PeriodStats
    let year: Int
    let month: Int
    let hasData: Bool
    let incomplete: Bool
    let startsLate: Bool
    let endsEarly: Bool
    let daysWithData: Int
    let calendarDays: Int
    /// nil where the data cannot say: no home to count trips from, no visits.
    let trips: Int?
    let places: Int?

    var id: Int { year * 100 + month }

    fileprivate init(_ p: PeriodStats) {
        core = p
        year = Int(p.year)
        month = Int(p.month)
        hasData = p.hasData
        incomplete = p.status == .incomplete
        startsLate = p.startsLate
        endsEarly = p.endsEarly
        daysWithData = Int(p.daysWithData)
        calendarDays = Int(p.calendarDays)
        trips = p.trips.map { Int(truncating: $0) }
        places = p.places.map { Int(truncating: $0) }
    }

    static func == (a: StatPeriod, b: StatPeriod) -> Bool { a.core === b.core }

    /// The part of the period the data covers, first and last day.
    var firstDay: Date { CoreTimeline.localDay(Int64(core.firstEpochDay)) }
    var lastDay: Date { CoreTimeline.localDay(Int64(core.lastEpochDay)) }

    /// The same as the date filter wants it.
    var range: ClosedRange<Date> { Calendar.gregorian().dayRange(from: firstDay, to: lastDay) }

    /// Noon of the period's first day, for its name.
    var nameDate: Date {
        let c = DateComponents(year: year, month: max(1, month), day: 1, hour: 12)
        return Calendar.gregorian().date(from: c) ?? firstDay
    }

    func meters(flights: Bool) -> Double { core.meters(includeFlights: flights) }

    /// Longest distance first.
    func movements(flights: Bool) -> [MovementStat] {
        core.movements(includeFlights: flights).compactMap { row in
            Movement(rawValue: row.group.name).map {
                MovementStat(movement: $0, trips: Int(row.trips), meters: row.distanceMeters)
            }
        }
    }

    /// False where the figure is a dash.
    func has(_ choice: StatChoice) -> Bool { core.has(metric: choice.core) }

    /// The height of the bar: kilometres, or a count.
    func value(_ choice: StatChoice, flights: Bool) -> Double {
        core.value(metric: choice.core, includeFlights: flights)
    }

    /// A line of the list: a period with data, or a run of empty ones.
    struct Row: Identifiable, Equatable {
        let from: StatPeriod
        let to: StatPeriod
        var id: Int { from.id }
    }

    /// Newest first.
    static func rows(_ periods: [StatPeriod]) -> [Row] {
        TimelineStatisticsKt.periodRows(periods: periods.map(\.core)).map {
            Row(from: StatPeriod($0.from), to: StatPeriod($0.to))
        }
    }

    /// Where the chart's one or two dashed lines go.
    static func chartLines(max: Double, wholeNumbers: Bool) -> [Double] {
        TimelineStatisticsKt.chartLines(max: max, wholeNumbers: wholeNumbers).map(\.doubleValue)
    }

    /// Whether their numbers go to the start of the chart, off the tall bars.
    static func chartNumbersAtStart(values: [Double], lines: [Double], covered: Int) -> Bool {
        TimelineStatisticsKt.chartNumbersAtStart(
            values: values.map { KotlinDouble(double: $0) },
            lines: lines.map { KotlinDouble(double: $0) },
            covered: Int32(covered)
        )
    }
}

/// Months and years of everything that is loaded. Immutable, as the session is.
final class CoreStatistics: @unchecked Sendable {
    private let core: TimelineStatistics
    let all: StatPeriod?
    /// From the first year with data to the last, none left out.
    let years: [StatPeriod]
    private let months: [Int: [StatPeriod]]

    fileprivate init(_ core: TimelineStatistics) {
        self.core = core
        all = core.all.map { StatPeriod($0) }
        let years = core.years.map { StatPeriod($0) }
        self.years = years
        months = Dictionary(uniqueKeysWithValues: years.map { y in
            (y.year, core.monthsOf(year: Int32(y.year)).map { StatPeriod($0) })
        })
    }

    var isEmpty: Bool { years.isEmpty }

    /// All twelve.
    func months(of year: Int) -> [StatPeriod] { months[year] ?? [] }

    /// The months of [year], or a row for each year when it is nil.
    func csv(year: Int?) -> (name: String, text: String) {
        if let year {
            return (StatisticsCsvKt.monthsCsvName(year: Int32(year)),
                    StatisticsCsvKt.monthsCsv(statistics: core, year: Int32(year)))
        }
        return (StatisticsCsvKt.YEARS_CSV_NAME, StatisticsCsvKt.yearsCsv(statistics: core))
    }
}

extension CoreTimeline {
    /// Walks every point the first time: call off the main thread.
    func statistics() -> CoreStatistics { CoreStatistics(session.statistics) }
}
