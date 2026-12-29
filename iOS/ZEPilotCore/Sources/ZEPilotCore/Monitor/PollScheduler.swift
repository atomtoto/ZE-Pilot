import Foundation

/// What is known about the version of a computer.
enum LayoutState: Hashable, Sendable {
    case undetected
    case found(String)
    /// It answered, but like no version in the definition.
    case unrecognized
}

/// Decides what to ask next. It holds no clock and sends nothing, which keeps it easy to test.
struct PollScheduler {
    /// Everything one question to one computer can answer.
    struct Poll: Hashable {
        let ecuId: String
        let send: [UInt8]
        let entries: [RequestDefinition]
    }

    enum Action: Equatable {
        case ask(Poll)
        /// The version of this computer must be known before its values can be asked for.
        case detectLayout(ecuId: String)
        case listen(BroadcastDefinition)
        case wait(TimeInterval)
    }

    private enum Item: Hashable {
        case poll(Int)
        case broadcast(Int)
    }

    private enum Timing {
        /// Never asked yet.
        case wanted(since: Date)
        case asked(at: Date)
        /// Asked without an answer: worth another try before a long period is over.
        case unanswered(at: Date)

        /// When the item is due, and the time after which it is one period late.
        func due(period: TimeInterval) -> (date: Date, urgency: TimeInterval) {
            switch self {
            case .wanted(let date): (date, min(period, PollScheduler.firstAskPeriod))
            case .asked(let date): (date.addingTimeInterval(period), period)
            case .unanswered(let date):
                (date.addingTimeInterval(min(period, PollScheduler.retryPeriod)), min(period, PollScheduler.retryPeriod))
            }
        }
    }

    private struct Candidate {
        let item: Item
        let ecuId: String?
        let score: Double
    }

    /// A listening takes most of a second, during which nothing is asked.
    private static let timeBetweenListenings: TimeInterval = 5
    /// Something never asked yet must not wait for its long period to make it urgent.
    private static let firstAskPeriod: TimeInterval = 5
    private static let retryPeriod: TimeInterval = 30
    private static let failuresBeforeBackOff = 3
    private static let backOff: (first: TimeInterval, longest: TimeInterval) = (5, 60)

    let polls: [Poll]
    let broadcasts: [BroadcastDefinition]
    var rate: RefreshRate
    private(set) var layouts: [String: LayoutState] = [:]

    /// The signal each element belongs to: `cell.12` is asked for by asking for `cell`.
    private let owners: [String: String]
    /// Ids of the signals a screen shows.
    private var demand: Set<String> = []
    private var timings: [Item: Timing] = [:]
    private var unsupported: Set<Int> = []
    private var failures: [String: Int] = [:]
    private var blockedUntil: [String: Date] = [:]
    private var lastListening: Date?

    init(definition: VehicleDefinition, rate: RefreshRate, demand: Set<String>) {
        var order: [Poll] = []
        for request in definition.requests {
            if let index = order.firstIndex(where: { $0.ecuId == request.ecuId && $0.send == request.send }) {
                order[index] = Poll(ecuId: request.ecuId, send: request.send, entries: order[index].entries + [request])
            } else {
                order.append(Poll(ecuId: request.ecuId, send: request.send, entries: [request]))
            }
        }
        polls = order
        broadcasts = definition.broadcasts
        self.rate = rate
        var owners: [String: String] = [:]
        for signal in (definition.requests.flatMap(\.signals) + definition.broadcasts.flatMap(\.signals)) where signal.array != nil {
            for id in signal.readingIds { owners[id] = signal.id }
        }
        self.owners = owners
        for ecu in definition.ecus where !ecu.layouts.isEmpty { layouts[ecu.id] = .undetected }
        setDemand(demand)
    }

    /// Takes ids of signals, of elements such as `cell.12`, and of calculated values, which need
    /// the signals they are calculated from.
    mutating func setDemand(_ ids: Set<String>) {
        demand = Set(ids.flatMap { id in DerivedSignal(rawValue: id)?.inputs ?? [owners[id] ?? id] })
    }

    // MARK: Choosing

    /// The most overdue item, or how long to wait for the next one.
    /// - Parameter selectedEcuId: the computer the adapter is set up for. Changing costs three commands.
    mutating func next(at now: Date, selectedEcuId: String?, canListen: Bool) -> Action {
        var candidates: [Candidate] = []
        var nextDate = Date.distantFuture

        for (item, ecuId, period) in wantedItems(canListen: canListen) {
            let timing = timings[item] ?? .wanted(since: now)
            timings[item] = timing
            var (due, urgency) = timing.due(period: period)
            let score = now.timeIntervalSince(due) / urgency
            if let ecuId, let blocked = blockedUntil[ecuId] { due = max(due, blocked) }
            if ecuId == nil, let lastListening {
                due = max(due, lastListening.addingTimeInterval(Self.timeBetweenListenings))
            }
            if due <= now {
                candidates.append(Candidate(item: item, ecuId: ecuId, score: score))
            } else {
                nextDate = min(nextDate, due)
            }
        }

        guard let top = candidates.map(\.score).max() else {
            return .wait(min(nextDate.timeIntervalSince(now), Self.backOff.longest))
        }
        let close = candidates.filter { $0.score >= top * 0.8 }
        let sameEcu = close.filter { $0.ecuId != nil && $0.ecuId == selectedEcuId }
        // `max` keeps the last of equals; the definition order must win.
        let pool = sameEcu.isEmpty ? close : sameEcu
        let best = pool.dropFirst().reduce(pool[0]) { $1.score > $0.score ? $1 : $0 }
        return action(for: best.item)
    }

    /// Computers that have a question due now, for the count of unanswered rounds.
    func ecusDue(at now: Date) -> Set<String> {
        Set(wantedItems(canListen: false).compactMap { item, ecuId, period in
            guard let ecuId, blockedUntil[ecuId] ?? .distantPast <= now else { return nil }
            return timings[item]?.due(period: period).date ?? now <= now ? ecuId : nil
        })
    }

    /// The first question of the definition that needs no layout, to find out whether the van is awake.
    var wakeProbe: Poll? {
        polls.first { poll in poll.entries.contains { $0.demand == .always && $0.layoutId == nil } }
    }

    private func wantedItems(canListen: Bool) -> [(Item, ecuId: String?, period: TimeInterval)] {
        var items: [(Item, ecuId: String?, period: TimeInterval)] = []
        for (index, poll) in polls.enumerated() where !unsupported.contains(index) {
            if let period = poll.entries.filter(isWanted).map(\.period).min() {
                items.append((.poll(index), poll.ecuId, period * rate.factor))
            }
        }
        if canListen {
            for (index, frame) in broadcasts.enumerated() where isWanted(frame.signals, frame.demand) {
                items.append((.broadcast(index), nil, frame.period * rate.factor))
            }
        }
        return items
    }

    private func isWanted(_ request: RequestDefinition) -> Bool {
        if let layoutId = request.layoutId {
            switch layouts[request.ecuId] {
            case .found(layoutId), .undetected: break
            default: return false
            }
        }
        return isWanted(request.signals, request.demand)
    }

    private func isWanted(_ signals: [SignalDefinition], _ demand: Demand) -> Bool {
        demand != .visible || signals.contains { self.demand.contains($0.id) }
    }

    private func action(for item: Item) -> Action {
        switch item {
        case .broadcast(let index): return .listen(broadcasts[index])
        case .poll(let index):
            let poll = polls[index]
            if layouts[poll.ecuId] == .undetected { return .detectLayout(ecuId: poll.ecuId) }
            return .ask(poll)
        }
    }

    // MARK: What happened

    mutating func didAsk(_ poll: Poll, at now: Date, wasAnswered: Bool) {
        guard let index = polls.firstIndex(of: poll) else { return }
        timings[.poll(index)] = wasAnswered ? .asked(at: now) : .unanswered(at: now)
    }

    mutating func didListen(to frame: BroadcastDefinition, at now: Date) {
        lastListening = now
        if let index = broadcasts.firstIndex(of: frame) { timings[.broadcast(index)] = .asked(at: now) }
    }

    mutating func didAnswer(ecuId: String) {
        failures[ecuId] = nil
        blockedUntil[ecuId] = nil
    }

    /// A computer that stays silent is asked less and less often.
    mutating func didNotAnswer(ecuId: String, at now: Date) {
        let count = failures[ecuId, default: 0] + 1
        failures[ecuId] = count
        guard count >= Self.failuresBeforeBackOff else { return }
        let doublings = Double(count - Self.failuresBeforeBackOff)
        let delay = min(Self.backOff.first * pow(2, doublings), Self.backOff.longest)
        blockedUntil[ecuId] = now.addingTimeInterval(delay)
    }

    /// The van woke up: its computers are worth asking again at once.
    mutating func forgetSilence() {
        failures.removeAll()
        blockedUntil.removeAll()
    }

    /// The computer does not know the request: never ask again on this connection.
    mutating func isNotSupported(_ poll: Poll) {
        if let index = polls.firstIndex(of: poll) { unsupported.insert(index) }
    }

    mutating func setLayout(_ layoutId: String?, ecuId: String) {
        layouts[ecuId] = layoutId.map(LayoutState.found) ?? .unrecognized
    }
}
