import Foundation
import Testing
@testable import ZEPilotCore

@Suite struct PollSchedulerTests {
    let start = VirtualTime.start
    let definition = VehicleDefinition.kangoo

    private func scheduler(_ demand: Set<String> = [], rate: RefreshRate = .normal) -> PollScheduler {
        PollScheduler(definition: definition, rate: rate, demand: demand)
    }

    /// Plays a van where everything answers at once, and notes what was asked and when.
    private func play(
        _ scheduler: inout PollScheduler, for duration: TimeInterval, step: TimeInterval = 0.05, selected: String? = nil
    ) -> [(time: TimeInterval, name: String)] {
        var asked: [(TimeInterval, String)] = []
        var time: TimeInterval = 0
        var selected = selected
        while time < duration {
            let now = start.addingTimeInterval(time)
            switch scheduler.next(at: now, selectedEcuId: selected, canListen: true) {
            case .ask(let poll):
                asked.append((time, Hex.string(poll.send)))
                scheduler.didAsk(poll, at: now, wasAnswered: true)
                selected = poll.ecuId
                time += step
            case .detectLayout(let ecuId):
                asked.append((time, "layout " + ecuId))
                let layouts = ["lbc": "lbc.lg", "bcb": "bcb.7kw", "peb": "peb.inv"]
                scheduler.setLayout(layouts[ecuId], ecuId: ecuId)
                time += step
            case .listen(let frame):
                asked.append((time, frame.id))
                scheduler.didListen(to: frame, at: now)
                time += 0.7
            case .wait(let rest):
                #expect(rest > 0)
                time += rest
            }
        }
        return asked
    }

    private func gaps(_ asked: [(time: TimeInterval, name: String)], _ name: String) -> [TimeInterval] {
        let times = asked.filter { $0.name == name }.map(\.time)
        return zip(times, times.dropFirst()).map { $1 - $0 }
    }

    @Test func respectsThePeriods() {
        var scheduler = scheduler()
        let asked = play(&scheduler, for: 120)
        for (request, period) in [("222003", 1.0), ("223204", 1), ("223203", 2), ("222002", 5), ("222001", 30)] {
            let gaps = gaps(asked, request)
            #expect(!gaps.isEmpty)
            #expect(gaps.allSatisfy { $0 >= period - 0.001 && $0 < period + 1.5 }, "\(request)")
        }
    }

    @Test func slowsDown() {
        var scheduler = scheduler(rate: .slow)
        let asked = play(&scheduler, for: 60)
        #expect(gaps(asked, "222003").allSatisfy { $0 >= 2.999 && $0 < 4.5 })
    }

    @Test func asksOnlyForWhatIsShown() {
        var hidden = scheduler()
        let names = Set(play(&hidden, for: 60).map(\.name))
        #expect(names.isDisjoint(with: ["022141", "2141", "2142", "2104", "223206", "frame.65B"]))

        var shown = scheduler(["cell.70", "battery.soh", "charge.status"])
        let shownNames = Set(play(&shown, for: 60).map(\.name))
        #expect(shownNames.isSuperset(of: ["2141", "2142", "223206", "frame.65B"]))
        #expect(!shownNames.contains("2104"))
    }

    @Test func asksForTheInputsOfCalculatedValues() {
        var scheduler = scheduler(["derived.cell.delta"])
        #expect(Set(play(&scheduler, for: 30).map(\.name)).isSuperset(of: ["2141", "2142"]))
    }

    @Test func asksOnceForWhatHardlyChanges() {
        var scheduler = scheduler()
        let asked = play(&scheduler, for: 300)
        for request in ["2181", "2233D4", "2119", "2166"] {
            #expect(asked.count { $0.name == request } == 1, "\(request)")
        }
    }

    /// Requests of different layouts with the same bytes are one question.
    @Test func asksTheSameBytesOnce() {
        let sends = scheduler().polls.map { $0.ecuId + Hex.string($0.send) }
        #expect(Set(sends).count == sends.count)
        #expect(scheduler().polls.first { $0.send == bytes("2101") }?.entries.count == 3)
    }

    @Test func listensAtMostEveryFiveSeconds() {
        var scheduler = scheduler(["charge.status", "charge.pilotCurrent", "trip.recovered"])
        let times = play(&scheduler, for: 120).filter { $0.name.hasPrefix("frame") }.map(\.time)
        #expect(times.count > 10)
        #expect(zip(times, times.dropFirst()).allSatisfy { $1 - $0 >= 4.999 })
    }

    @Test func neverListensWhenTheAdapterCannot() {
        var scheduler = scheduler(["charge.status"])
        for second in 0..<100 {
            let now = start.addingTimeInterval(Double(second))
            switch scheduler.next(at: now, selectedEcuId: nil, canListen: false) {
            case .listen: Issue.record("listened")
            case .ask(let poll): scheduler.didAsk(poll, at: now, wasAnswered: true)
            case .detectLayout(let ecuId): scheduler.setLayout(nil, ecuId: ecuId)
            case .wait: break
            }
        }
    }

    /// Going from one computer to another costs three commands each time.
    @Test func staysOnTheSelectedComputer() {
        var scheduler = scheduler(["lbc.current", "charger.outputPower", "motor.torque"])
        let first = scheduler.next(at: start, selectedEcuId: "cluster", canListen: true)
        guard case .ask(let poll) = first else {
            Issue.record("expected a question, got \(first)")
            return
        }
        #expect(poll.ecuId == "cluster")
        // Without a computer selected, the order of the definition decides.
        guard case .ask(let other) = self.scheduler().firstAction(at: start) else {
            Issue.record("expected a question")
            return
        }
        #expect(Hex.string(other.send) == "222002")
    }

    @Test func detectsTheLayoutFirst() {
        var scheduler = scheduler(["lbc.current"])
        let asked = play(&scheduler, for: 10).map(\.name)
        let detection = asked.firstIndex(of: "layout lbc")
        let question = asked.firstIndex(of: "2101")
        #expect(detection != nil && question != nil)
        if let detection, let question { #expect(detection < question) }
    }

    @Test func skipsWhatNeedsAnUnknownLayout() {
        var scheduler = scheduler(["lbc.current", "cell"])
        scheduler.setLayout(nil, ecuId: "lbc")
        let names = Set(play(&scheduler, for: 30).map(\.name))
        #expect(!names.contains("2101") && !names.contains("layout lbc"))
        // The cells are read the same way on every version.
        #expect(names.contains("2141"))
    }

    @Test func skipsTheRequestsOfOtherLayouts() {
        var scheduler = scheduler(["motor.torque"])
        let names = Set(play(&scheduler, for: 30).map(\.name))
        #expect(names.contains("222002"))
        #expect(!names.contains("223025"))
    }

    @Test func neverAsksAgainWhatIsNotSupported() throws {
        var scheduler = scheduler()
        let speed = try #require(scheduler.polls.first { Hex.string($0.send) == "222003" })
        scheduler.isNotSupported(speed)
        #expect(!play(&scheduler, for: 60).map(\.name).contains("222003"))
    }

    /// One missed answer must not cost ten minutes.
    @Test func triesAgainSoonWhatWasNotAnswered() throws {
        var scheduler = scheduler()
        _ = play(&scheduler, for: 10)
        let service = try #require(scheduler.polls.first { Hex.string($0.send) == "2119" })
        let asked = start.addingTimeInterval(10)
        scheduler.didAsk(service, at: asked, wasAnswered: false)
        var next: TimeInterval?
        for second in 10..<100 where next == nil {
            let now = start.addingTimeInterval(Double(second))
            while case .ask(let poll) = scheduler.next(at: now, selectedEcuId: nil, canListen: false) {
                if poll == service { next = now.timeIntervalSince(asked) }
                scheduler.didAsk(poll, at: now, wasAnswered: true)
            }
        }
        #expect(next == 30)
    }

    @Test func backsOffFromASilentComputer() {
        var scheduler = scheduler(["charger.outputPower"])
        var times: [TimeInterval] = []
        var time: TimeInterval = 0
        while time < 400 {
            let now = start.addingTimeInterval(time)
            switch scheduler.next(at: now, selectedEcuId: "bcb", canListen: false) {
            case .detectLayout("bcb"):
                times.append(time)
                scheduler.didNotAnswer(ecuId: "bcb", at: now)
            case .detectLayout(let ecuId): scheduler.setLayout(nil, ecuId: ecuId)
            case .ask(let poll): scheduler.didAsk(poll, at: now, wasAnswered: true)
            default: break
            }
            time += 0.1
        }
        let gaps = zip(times, times.dropFirst()).map { $1 - $0 }
        #expect(gaps.count > 6)
        for (gap, expected) in zip(gaps.dropFirst(2), [5.0, 10, 20, 40, 60, 60]) {
            #expect(gap >= expected - 0.001 && gap < expected + 3, "\(gaps)")
        }
        scheduler.didAnswer(ecuId: "bcb")
        #expect(scheduler.ecusDue(at: start.addingTimeInterval(time)).contains("bcb"))
    }
}

private extension PollScheduler {
    func firstAction(at now: Date) -> Action {
        var copy = self
        return copy.next(at: now, selectedEcuId: nil, canListen: true)
    }
}
