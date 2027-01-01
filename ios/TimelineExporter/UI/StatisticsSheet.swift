import SwiftUI

/// Months and years of everything that is loaded. The filters do not touch it,
/// and it changes nothing but the dates on the map, and those only when asked.
struct StatisticsSheet: View {
    @Environment(TimelineStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let statistics: CoreStatistics

    @State private var byYears = false
    @State private var pickedYear = 0
    @State private var pickedMonth = 0
    @State private var choice = StatChoice.distance

    /// From this width the list of periods stands beside the figures.
    static let twoColumnsFrom: CGFloat = 720

    init(statistics: CoreStatistics, pick: (year: Int, month: Int)? = nil) {
        self.statistics = statistics
        _pickedYear = State(initialValue: pick?.year ?? 0)
        _pickedMonth = State(initialValue: pick?.month ?? 0)
    }

    private var year: StatPeriod? {
        statistics.years.first { $0.year == pickedYear } ?? statistics.years.last
    }

    var body: some View {
        NavigationStack {
            GeometryReader { geometry in
                if let year {
                    content(year: year, width: geometry.size.width)
                }
            }
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationTitle(L.s("stats_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L.s("whats_new_close")) { dismiss() }
                        .accessibilityIdentifier("statisticsClose")
                }
            }
        }
        .presentationDetents([.large])
        .onDisappear { store.clearStatisticsMessage() }
    }

    @ViewBuilder
    private func content(year: StatPeriod, width: CGFloat) -> some View {
        let months = statistics.months(of: year.year)
        let month = byYears ? nil : months.first { $0.month == pickedMonth && $0.hasData }
        let shown = byYears ? (statistics.all ?? year) : (month ?? year)
        let bars = byYears ? statistics.years : months
        if width >= Self.twoColumnsFrom {
            VStack(spacing: 8) {
                note
                HStack(alignment: .top, spacing: 14) {
                    ScrollView {
                        VStack(spacing: 10) {
                            tabs
                            if !byYears { yearSwitch(year) }
                            list(bars, selected: month)
                        }
                        .padding(.bottom, 16)
                    }
                    .frame(width: (width - 46) * 0.37)
                    ScrollView {
                        VStack(spacing: 12) {
                            figures(shown, bars: bars, year: year, month: month, wide: true)
                            movements(shown)
                            actions(shown, year: year)
                        }
                        .padding(.bottom, 16)
                    }
                }
            }
            .padding(.horizontal, 16)
        } else {
            ScrollView {
                VStack(spacing: 12) {
                    note
                    tabs
                    figures(shown, bars: bars, year: year, month: month, wide: false)
                    actions(shown, year: year)
                    movements(shown)
                    list(bars, selected: month)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
                .frame(maxWidth: .infinity)
            }
        }
    }

    private func show(byYears: Bool, year: Int, month: Int) {
        self.byYears = byYears
        pickedYear = year
        pickedMonth = month
        store.clearStatisticsMessage()
    }

    /// A year in the Years view opens its months; a month is picked, and
    /// picked again gives the whole year back.
    private func pick(_ p: StatPeriod) {
        let again = !byYears && p.year == year?.year && p.month == pickedMonth
        show(byYears: false, year: p.year, month: again ? 0 : p.month)
    }

    // MARK: Parts

    private var note: some View {
        Text(L.s("stats_note"))
            .font(.footnote)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
    }

    private var tabs: some View {
        Picker(selection: Binding(
            get: { byYears },
            set: { show(byYears: $0, year: year?.year ?? 0, month: $0 ? 0 : pickedMonth) }
        )) {
            Text(L.s("stats_months")).tag(false)
            Text(L.s("stats_years")).tag(true)
        } label: {
            EmptyView()
        }
        .pickerStyle(.segmented)
        .accessibilityIdentifier("statisticsPeriod")
    }

    private func yearSwitch(_ year: StatPeriod) -> some View {
        HStack {
            step("chevron.backward", "stats_previous_year", to: year.year - 1,
                 enabled: year.year > (statistics.years.first?.year ?? 0))
            Text(StatText.name(year))
                .font(.headline)
                .frame(maxWidth: .infinity)
                .accessibilityAddTraits(.isHeader)
            step("chevron.forward", "stats_next_year", to: year.year + 1,
                 enabled: year.year < (statistics.years.last?.year ?? 0))
        }
    }

    private func step(_ symbol: String, _ label: String, to year: Int, enabled: Bool) -> some View {
        Button { show(byYears: false, year: year, month: 0) } label: {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .frame(width: Design.minTarget, height: Design.minTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .disabled(!enabled)
        .accessibilityLabel(L.s(label))
    }

    private func figures(_ shown: StatPeriod, bars: [StatPeriod], year: StatPeriod, month: StatPeriod?,
                         wide: Bool) -> some View {
        let centered = !wide && !byYears && month == nil
        return StatCard {
            VStack(alignment: .leading, spacing: 4) {
                if centered {
                    yearSwitch(year)
                } else {
                    HStack {
                        Text(byYears ? L.s("stats_all_years") : StatText.name(shown))
                            .font(.headline)
                            .accessibilityAddTraits(.isHeader)
                        Spacer(minLength: 8)
                        if month != nil {
                            Button(L.s("stats_whole_year")) { show(byYears: false, year: year.year, month: 0) }
                                .font(.subheadline)
                                .buttonStyle(.borderless)
                        }
                    }
                    .frame(minHeight: 30)
                }
                Text(StatText.coverage(shown))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(centered ? .center : .leading)
                    .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
            }
            tiles(shown)
            Text(StatText.caption(choice, years: byYears))
                .font(.footnote)
                .foregroundStyle(.secondary)
            StatChart(bars: bars, selected: month, choice: choice, flights: store.statisticsFlights, pick: pick)
            Divider()
            // Always here, also when it changes nothing in sight: a switch that
            // comes and goes with the tiles moves everything under it.
            Toggle(isOn: Bindable(store).statisticsFlights) {
                if choice == .distance {
                    Text(L.s("stats_include_flights"))
                } else {
                    OptionLabel(title: L.s("stats_include_flights"), hint: L.s("stats_distance_only"))
                }
            }
            .accessibilityIdentifier("statisticsFlights")
        }
    }

    /// Four in a row where they fit at their own size, two by two elsewhere.
    private func tiles(_ shown: StatPeriod) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                ForEach(StatChoice.allCases) { tile($0, shown, minWidth: 96) }
            }
            Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                GridRow { tile(.distance, shown); tile(.days, shown) }
                GridRow { tile(.trips, shown); tile(.places, shown) }
            }
        }
    }

    private func tile(_ c: StatChoice, _ shown: StatPeriod, minWidth: CGFloat = 0) -> some View {
        let selected = c == choice
        let shape = RoundedRectangle(cornerRadius: Design.controlRadius)
        return Button { choice = c } label: {
            VStack(alignment: .leading, spacing: 1) {
                Text(StatText.figure(shown, c, flights: store.statisticsFlights))
                    .font(.headline)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                Text(StatText.label(c))
                    .font(.caption)
                    .foregroundStyle(selected ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                    .multilineTextAlignment(.leading)
            }
            .foregroundStyle(selected ? AnyShapeStyle(.tint) : AnyShapeStyle(.primary))
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(minWidth: minWidth, maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .background(selected ? Color.accentColor.opacity(Design.selectedRowOpacity) : .clear, in: shape)
            .overlay(shape.strokeBorder(selected ? Color.accentColor : Color(.separator), lineWidth: selected ? 2 : 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("stat-\(c.rawValue)")
    }

    private func actions(_ shown: StatPeriod, year: StatPeriod) -> some View {
        StatCard {
            if !byYears {
                Button {
                    store.showOnMap(shown)
                    dismiss()
                } label: {
                    actionLabel(L.f("stats_show_on_map", StatText.name(shown)), symbol: "mappin.and.ellipse")
                }
                .accessibilityIdentifier("statisticsMap")
                Divider()
            }
            Button {
                Task { await store.exportStatistics(year: byYears ? nil : year.year) }
            } label: {
                actionLabel(
                    L.f("stats_export_csv", byYears ? L.s("stats_all_years") : StatText.name(year)),
                    hint: L.s(byYears ? "stats_row_per_year" : "stats_row_per_month"),
                    symbol: "square.and.arrow.up"
                )
            }
            .accessibilityIdentifier("statisticsExport")
            if let message = store.statisticsMessage {
                Text(message.text)
                    .font(.footnote)
                    .foregroundStyle(message.failed ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
            }
        }
        .buttonStyle(.borderless)
    }

    private func actionLabel(_ title: String, hint: String? = nil, symbol: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: symbol).frame(width: 24).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                if let hint { Text(hint).font(.caption).foregroundStyle(.secondary) }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .frame(minHeight: 30)
        .contentShape(Rectangle())
    }

    @ViewBuilder
    private func movements(_ shown: StatPeriod) -> some View {
        let rows = shown.movements(flights: store.statisticsFlights)
        let longest = rows.map(\.meters).max() ?? 0
        if !rows.isEmpty {
            StatCard {
                // The bar goes under its name where large text leaves it no room.
                ViewThatFits(in: .horizontal) {
                    Grid(alignment: .leading, horizontalSpacing: 10, verticalSpacing: 10) {
                        ForEach(rows) { row in
                            GridRow {
                                movementIcon(row)
                                Text(row.movement.label).fixedSize()
                                movementBar(row, longest: longest).frame(minWidth: 48)
                                movementValue(row).gridColumnAlignment(.trailing)
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                    VStack(spacing: 10) {
                        ForEach(rows) { row in
                            HStack(spacing: 10) {
                                movementIcon(row)
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack(alignment: .firstTextBaseline) {
                                        Text(row.movement.label)
                                        Spacer(minLength: 8)
                                        movementValue(row)
                                    }
                                    movementBar(row, longest: longest).frame(height: 5)
                                }
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                }
                .font(.subheadline)
            }
        }
    }

    private func movementIcon(_ row: MovementStat) -> some View {
        Image(systemName: row.movement.symbol)
            .foregroundStyle(.tint)
            .frame(width: 24)
            .accessibilityHidden(true)
    }

    private func movementBar(_ row: MovementStat, longest: Double) -> some View {
        GeometryReader { g in
            Capsule()
                .fill(.tint)
                .frame(width: max(3, g.size.width * (longest > 0 ? row.meters / longest : 0)), height: 5)
                .frame(maxHeight: .infinity)
        }
        .accessibilityHidden(true)
    }

    private func movementValue(_ row: MovementStat) -> some View {
        Text(Fmt.km(row.meters)).monospacedDigit().fixedSize()
    }

    // MARK: The list of periods

    private func list(_ periods: [StatPeriod], selected: StatPeriod?) -> some View {
        let rows = StatPeriod.rows(periods)
        return VStack(spacing: 0) {
            ForEach(rows) { row in
                if row != rows.first { Divider() }
                if row.from.hasData {
                    Button { pick(row.from) } label: { periodRow(row.from) }
                        .buttonStyle(.plain)
                        .background(row.from == selected ? Color.accentColor.opacity(Design.previewedRowOpacity) : .clear)
                        .accessibilityAddTraits(row.from == selected ? .isSelected : [])
                } else {
                    HStack {
                        Text(StatText.name(row))
                        Spacer(minLength: 8)
                        Text(L.s("stats_no_data"))
                    }
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 14)
                    .frame(minHeight: Design.minTarget)
                    .accessibilityElement(children: .combine)
                }
            }
        }
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: Design.cardRadius))
    }

    private func periodRow(_ p: StatPeriod) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(StatText.name(p)).font(.subheadline.weight(.semibold))
                if p.incomplete {
                    Text(L.s(p.month == 0 ? "stats_incomplete_year" : "stats_incomplete_month"))
                        .font(.caption.weight(.medium))
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1)
                        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 4))
                }
                Text(StatText.details(p)).font(.caption).foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            // The figure of the chosen tile, so the list and the chart agree.
            Text(StatText.figure(p, choice, flights: store.statisticsFlights))
                .font(.subheadline.weight(.semibold))
                .monospacedDigit()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .frame(minHeight: Design.minTarget)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

private struct StatCard<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: Design.cardRadius))
    }
}

// MARK: The chart

/// One bar a period. The bars are ordinary views in a row, so they mirror with
/// the language, take taps and are read out one by one.
private struct StatChart: View {
    /// Read so that the labels are measured again when the text size changes.
    @Environment(\.dynamicTypeSize) private var typeSize
    let bars: [StatPeriod]
    let selected: StatPeriod?
    let choice: StatChoice
    let flights: Bool
    let pick: (StatPeriod) -> Void

    private static let height: CGFloat = 104
    /// Room over the tallest bar for the upper line's number.
    private static let headroom: CGFloat = 14
    @State private var width: CGFloat = 320

    var body: some View {
        let values = bars.map { $0.has(choice) ? $0.value(choice, flights: flights) : 0 }
        let top = values.max() ?? 0
        let lines = StatPeriod.chartLines(max: top, wholeNumbers: choice != .distance)
        let slot = width / CGFloat(max(1, bars.count))
        let atStart = StatPeriod.chartNumbersAtStart(
            values: values, lines: lines,
            covered: slot > 0 ? Int(((Self.widest(lines.map(StatText.line), .regular, typeSize) + 4) / slot).rounded(.up)) : 0
        )
        VStack(spacing: 4) {
            HStack(alignment: .bottom, spacing: 0) {
                ForEach(Array(bars.enumerated()), id: \.element.id) { i, p in
                    bar(p, share: top > 0 ? values[i] / top : 0)
                }
            }
            .frame(height: Self.height)
            .background(alignment: .bottom) {
                ForEach(lines, id: \.self) { line in
                    DashedLine()
                        .stroke(Color(.separator), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
                        .frame(height: 1)
                        .offset(y: -Self.height * line / top)
                }
            }
            // At the edge where the bars are lower; over them all the same, on
            // the ground of the card, for when both edges are tall.
            .overlay(alignment: atStart ? .bottomLeading : .bottomTrailing) {
                ForEach(lines, id: \.self) { line in
                    Text(StatText.line(line))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 2)
                        .background(Color(.secondarySystemGroupedBackground).opacity(0.75),
                                    in: RoundedRectangle(cornerRadius: 3))
                        .offset(y: -Self.height * line / top - 1)
                        .allowsHitTesting(false)
                }
                .accessibilityHidden(true)
            }
            .padding(.top, Self.headroom)
            labels
        }
        .onGeometryChange(for: CGFloat.self, of: { $0.size.width }) { width = $0 }
    }

    private func bar(_ p: StatPeriod, share: Double) -> some View {
        let color = Color.accentColor.opacity(selected == nil || p == selected ? 1 : 0.35)
        return Button { pick(p) } label: {
            VStack(spacing: 0) {
                Spacer(minLength: 0)
                if share > 0 {
                    BarShape(color: color, hatched: p.incomplete)
                        .frame(width: min(44, width / CGFloat(max(1, bars.count)) * 0.78),
                               height: max(2, Self.height * share))
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!p.hasData)
        .accessibilityLabel(StatText.name(p))
        .accessibilityValue(StatText.spoken(p, choice, flights: flights))
        .accessibilityAddTraits(p == selected ? .isSelected : [])
    }

    /// Every label if they fit side by side, else every second, third…
    private var labels: some View {
        let names = bars.map(StatText.short)
        let every = Self.step(names, slot: width / CGFloat(max(1, bars.count)), typeSize: typeSize)
        let picked = selected.flatMap { s in bars.firstIndex(of: s) }
        return HStack(alignment: .top, spacing: 0) {
            ForEach(Array(bars.enumerated()), id: \.element.id) { i, p in
                // The picked period keeps its label whatever the step, and the
                // ones it would run into give way.
                let near = picked.map { $0 != i && abs($0 - i) < every } ?? false
                Text(i == picked || (i % every == 0 && !near) ? names[i] : " ")
                    .font(.caption2)
                    .fontWeight(i == picked ? .bold : nil)
                    .foregroundStyle(i == picked ? AnyShapeStyle(.primary)
                                     : p.hasData ? AnyShapeStyle(.secondary) : AnyShapeStyle(.quaternary))
                    .lineLimit(1)
                    .fixedSize()
                    .frame(minWidth: 0, maxWidth: .infinity)
            }
        }
        .accessibilityHidden(true)
    }

    /// Measured in the bold the picked one gets.
    static func step(_ names: [String], slot: CGFloat, typeSize: DynamicTypeSize) -> Int {
        let nameWidth = widest(names, .bold, typeSize)
        guard slot > 0, !names.isEmpty else { return 1 }
        return min(names.count, max(1, Int(((nameWidth + 3) / slot).rounded(.up))))
    }

    /// The width of the widest of [texts] as .caption2.
    private static func widest(_ texts: [String], _ weight: UIFont.Weight, _ typeSize: DynamicTypeSize) -> CGFloat {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(typeSize))
        let size = UIFont.preferredFont(forTextStyle: .caption2, compatibleWith: traits).pointSize
        let font = UIFont.systemFont(ofSize: size, weight: weight)
        return texts.map { ($0 as NSString).size(withAttributes: [.font: font]).width }.max() ?? 0
    }
}

private struct DashedLine: Shape {
    func path(in rect: CGRect) -> Path {
        Path { p in
            p.move(to: CGPoint(x: rect.minX, y: rect.maxY))
            p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        }
    }
}

private struct BarShape: View {
    let color: Color
    /// The data begins or ends inside the period.
    let hatched: Bool

    var body: some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: 3, topTrailingRadius: 3)
        if hatched {
            Canvas { gc, size in
                gc.fill(Path(CGRect(origin: .zero, size: size)), with: .color(color.opacity(0.25)))
                var x = -size.height
                while x < size.width {
                    var stripe = Path()
                    stripe.move(to: CGPoint(x: x, y: size.height))
                    stripe.addLine(to: CGPoint(x: x + size.height, y: 0))
                    gc.stroke(stripe, with: .color(color), lineWidth: 2.5)
                    x += 5
                }
            }
            .clipShape(shape)
        } else {
            shape.fill(color)
        }
    }
}

// MARK: Words

/// The names and figures of the statistics, as the device's language writes them.
enum StatText {
    /// Gregorian, as the data and the CSV are, whatever the region's calendar.
    private static var style: Date.FormatStyle {
        Date.FormatStyle(locale: .autoupdatingCurrent, calendar: .gregorian(), timeZone: .current)
    }

    /// In the digits of the language, as every other number here.
    private static func name(year: Int) -> String {
        year.formatted(.number.grouping(.never))
    }

    /// "2025", "May 2026".
    static func name(_ p: StatPeriod) -> String {
        if p.month == 0 { return name(year: p.year) }
        let name = p.nameDate.formatted(style.month(.wide).year())
        return name.prefix(1).localizedUppercase + name.dropFirst()
    }

    /// "Aug – Dec 2026", or one period's own name.
    static func name(_ row: StatPeriod.Row) -> String {
        if row.from == row.to { return name(row.from) }
        if row.from.month == 0 { return "\(name(year: row.from.year)) – \(name(year: row.to.year))" }
        let interval = Date.IntervalFormatStyle(locale: .autoupdatingCurrent, calendar: .gregorian(), timeZone: .current)
        return (row.from.nameDate..<row.to.nameDate).formatted(interval.month(.abbreviated).year())
    }

    /// "Jan" under a bar.
    static func short(_ p: StatPeriod) -> String {
        if p.month == 0 { return name(year: p.year) }
        let name = p.nameDate.formatted(style.month(.abbreviated))
        return name.hasSuffix(".") ? String(name.dropLast()) : name
    }

    static func label(_ c: StatChoice) -> String {
        switch c {
        case .distance: L.s("metric_distance")
        case .days: L.s("stats_days_with_data")
        case .trips: L.s("content_trips")
        case .places: L.s("content_places")
        }
    }

    /// The figure, or a dash where the data cannot give one.
    static func figure(_ p: StatPeriod, _ c: StatChoice, flights: Bool) -> String {
        guard p.has(c) else { return "—" }
        return c == .distance ? Fmt.km(p.meters(flights: flights)) : Fmt.grouped(Int(p.value(c, flights: flights)))
    }

    static func caption(_ c: StatChoice, years: Bool) -> String {
        switch c {
        case .distance: L.s("metric_distance") + ", km"
        case .days: L.s("stats_days_with_data")
        case .trips: L.s("content_trips") + " · " + L.s(years ? "stats_trips_hint_year" : "stats_trips_hint")
        case .places: L.s("stats_places") + " · " + L.s("stats_places_hint")
        }
    }

    static func line(_ value: Double) -> String {
        value.formatted(.number.precision(.fractionLength(0...3)))
    }

    /// "Data for 157 of 182 days · up to Jul 1, 2026".
    static func coverage(_ p: StatPeriod) -> String {
        let days = L.f("stats_coverage", Fmt.grouped(p.daysWithData), Fmt.grouped(p.calendarDays))
        return ([days] + limits(p)).joined(separator: " · ")
    }

    /// "up to Jul 1, 2026 · 1 day · 1 place".
    static func details(_ p: StatPeriod) -> String {
        var parts = limits(p) + [L.plural("map_day_count", p.daysWithData)]
        if let trips = p.trips, trips > 0 { parts.append(L.plural("trips_count", trips)) }
        if let places = p.places, places > 0 { parts.append(L.plural("places_count", places)) }
        return parts.joined(separator: " · ")
    }

    static func spoken(_ p: StatPeriod, _ c: StatChoice, flights: Bool) -> String {
        guard p.hasData else { return L.s("stats_no_data") }
        let status = p.incomplete ? [L.s(p.month == 0 ? "stats_incomplete_year" : "stats_incomplete_month")] : []
        return ([figure(p, c, flights: flights)] + status).joined(separator: ", ")
    }

    private static func limits(_ p: StatPeriod) -> [String] {
        guard p.incomplete else { return [] }
        var parts: [String] = []
        if p.startsLate { parts.append(L.f("stats_from", p.firstDay.formatted(dayStyle))) }
        if p.endsEarly { parts.append(L.f("stats_up_to", p.lastDay.formatted(dayStyle))) }
        return parts
    }

    private static var dayStyle: Date.FormatStyle {
        Date.FormatStyle(date: .abbreviated, time: .omitted, locale: .autoupdatingCurrent,
                         calendar: .gregorian(), timeZone: .current)
    }
}

// MARK: The sheet's size

/// On a wide window the sheet is large enough for two columns. iOS 17 has no
/// way to ask: there it stays the system's, in one.
struct StatisticsSheetSizing: ViewModifier {
    let window: CGSize

    func body(content: Content) -> some View {
        if #available(iOS 18, *) {
            content.presentationSizing(StatisticsPresentationSizing(window: window))
        } else {
            content
        }
    }

    /// nil where two columns would not fit: the system's own sheet.
    static func size(window: CGSize) -> CGSize? {
        let width = min(1040, window.width - 56)
        guard width >= StatisticsSheet.twoColumnsFrom, window.height >= 600 else { return nil }
        return CGSize(width: width, height: min(1000, window.height - 60))
    }
}

@available(iOS 18, *)
private struct StatisticsPresentationSizing: PresentationSizing {
    let window: CGSize

    func proposedSize(for root: PresentationSizingRoot, context: PresentationSizingContext) -> ProposedViewSize {
        if let size = StatisticsSheetSizing.size(window: window) { return ProposedViewSize(size) }
        return AutomaticPresentationSizing.automatic.proposedSize(for: root, context: context)
    }
}
