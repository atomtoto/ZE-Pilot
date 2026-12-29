import Foundation
import ZEPilotCore

/// Why there is no value to show.
enum ValueAbsence: Hashable {
    case notConnected, notRead
    /// The last answer is too old to be shown as current.
    case old
    case invalid, unsupported
}

/// One value of the van, observed on its own so that a change redraws only what shows it.
@Observable final class ValueStore: Identifiable {
    struct Sample: Hashable, Identifiable {
        let date: Date
        let value: Double
        /// Samples of the same run follow each other without a gap: only those may be joined by a line.
        let run: Int

        var id: Date { date }
    }

    /// How long the charts look back.
    static let historyLength: TimeInterval = 600

    let id: String
    /// The number or the raw state, only while it is current.
    private(set) var value: Double?
    private(set) var text: String?
    private(set) var absence = ValueAbsence.notConnected
    /// When the current value was read, or the last one there was.
    private(set) var date: Date?
    private(set) var raw: [UInt8] = []
    /// The van gave a value at least once on this connection.
    private(set) var hasAnswered = false
    private(set) var history: [Sample] = []

    @ObservationIgnored private var reading: Reading?

    init(id: String) {
        self.id = id
    }

    var isCurrent: Bool { value != nil || text != nil }

    func update(_ reading: Reading, at now: Date) {
        let previous = self.reading
        self.reading = reading
        raw = reading.raw
        guard reading.isFresh(at: now) else {
            clear(because: reading.status == .unsupported ? .unsupported : reading.status == .invalid ? .invalid : .old)
            return
        }
        value = reading.value
        text = reading.text
        date = reading.date
        hasAnswered = true
        if let value { remember(value, at: reading.date, after: previous) }
    }

    /// Withdraws a value that is too old.
    func expire(at now: Date) {
        if isCurrent, let reading, !reading.isFresh(at: now) { clear(because: .old) }
    }

    /// Nothing is known any more about the van.
    func disconnect() {
        reading = nil
        clear(because: .notConnected)
    }

    /// Forgets everything: another van, or another connection.
    func reset(to absence: ValueAbsence) {
        reading = nil
        clear(because: absence)
        date = nil
        raw = []
        hasAnswered = false
        history = []
    }

    private func clear(because absence: ValueAbsence) {
        value = nil
        text = nil
        self.absence = absence
    }

    private func remember(_ value: Double, at date: Date, after previous: Reading?) {
        if let last = history.last, last.date >= date { return }
        let follows = previous.map { $0.status == .valid && date.timeIntervalSince($0.date) <= $0.lifetime } ?? false
        let run = history.last.map { follows ? $0.run : $0.run + 1 } ?? 0
        let start = date.addingTimeInterval(-Self.historyLength)
        history.removeAll { $0.date < start }
        history.append(Sample(date: date, value: value, run: run))
    }
}

/// All the values of the van.
final class ValueBoard {
    private var stores: [String: ValueStore] = [:]
    /// The last readings as the engine gave them, for what it calculates.
    private(set) var readings: [String: Reading] = [:]
    private var absence = ValueAbsence.notConnected

    /// The store of a value, made the first time a screen or the van names it.
    subscript(id: String) -> ValueStore {
        if let store = stores[id] { return store }
        let store = ValueStore(id: id)
        store.reset(to: absence)
        stores[id] = store
        return store
    }

    func apply(_ new: [Reading], at now: Date) {
        for reading in new {
            readings[reading.signalId] = reading
            self[reading.signalId].update(reading, at: now)
        }
    }

    func expire(at now: Date) {
        for store in stores.values { store.expire(at: now) }
    }

    /// A new connection starts: nothing was read yet.
    func start() {
        absence = .notRead
        readings = [:]
        for store in stores.values { store.reset(to: absence) }
    }

    /// The connection is over: no value is current any more, but the charts may stay.
    func stop(keepsCharts: Bool = true) {
        absence = .notConnected
        readings = [:]
        for store in stores.values {
            if keepsCharts { store.disconnect() } else { store.reset(to: absence) }
        }
    }
}
