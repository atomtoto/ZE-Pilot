import Foundation
import Synchronization
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct FaultReaderTests {
    private func reader(_ harness: Harness, _ session: ElmSession? = nil) -> FaultReader {
        FaultReader(session: session ?? harness.session, definition: harness.definition, clock: harness.time.clock)
    }

    @Test func readsAFault() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let result = try await reader(harness).read(harness.definition[ecu: "evc"])
            guard case .faults(let faults) = result, let fault = faults.first else {
                Issue.record("expected a fault, got \(result)")
                return
            }
            #expect(faults.count == 1)
            #expect(fault.codeText == "P0560-16")
            #expect(fault.isStored && !fault.isActive)
            #expect(fault.title != nil && fault.failure != nil)
            #expect(try await reader(harness).details(fault) == [
                .firstSeenAt: 46500, .lastSeenAt: 47930, .distancePresent: 12, .occurrences: 3,
            ])
        }
    }

    /// The version found decides which request reads the faults.
    @Test func usesTheRequestOfTheLayout() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            #expect(try await reader(harness).read(harness.definition[ecu: "peb"]) == .none)
            #expect(harness.session.log.vehicleRequests == ["0322700F", "031902AF"])
        }
    }

    @Test func leavesOutRefusedDetails() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting([
                "06190605601687": "7EC037F1931AAAAAAAA",
                // Too short, and then about another record.
                "06190605601685": "7EC075906056016282A",
                "06190605601686": "7EC1009590605601628\r7EC2185010203AAAAAA",
            ])
            guard case .faults(let faults) = try await reader(harness, session).read(harness.definition[ecu: "evc"]) else {
                Issue.record("expected a fault")
                return
            }
            #expect(try await reader(harness, session).details(faults[0]) == [.occurrences: 3])
        }
    }

    @Test(arguments: ["763037F1911AAAAAAAA", "NO DATA"])
    func triesTheFallback(_ firstAnswer: String) async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting([
                "031902FF": firstAnswer.replacing("763", with: "760"),
                "0317FF00": "7600557014021E0AAAA",
            ])
            let result = try await reader(harness, session).read(harness.definition[ecu: "abs"])
            guard case .faults(let faults) = result else {
                Issue.record("expected a fault, got \(result)")
                return
            }
            #expect(faults.map(\.codeText) == ["C0021"])
            #expect(faults[0].isActive && faults[0].isStored && faults[0].failureType == nil)
        }
    }

    /// The first refusal says more than a silence.
    @Test func keepsTheRefusalWhenTheFallbackIsSilent() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting(["031902FF": "760037F1911AAAAAAAA", "0317FF00": "NO DATA"])
            let result = try await reader(harness, session).read(harness.definition[ecu: "abs"])
            #expect(result == .refused(.serviceNotSupported))
        }
    }

    /// It did answer: "no answer" would be wrong.
    @Test(arguments: ["7EC100B5902FF056016", "7EC0459020FAA", "BUFFER FULL", "7EC0359"])
    func tellsADamagedListFromSilence(_ answer: String) async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting(["031902AF": answer])
            #expect(try await reader(harness, session).read(harness.definition[ecu: "evc"]) == .unreadable)
        }
    }

    /// More bytes than announced would hide a fault, or show one that is not there.
    @Test(arguments: [("01011260", 1), ("00", 0), ("02011260", nil), ("0201126001", nil), ("0101126000", nil)])
    func countsTheFaultsOfOldComputers(_ data: String, _ count: Int?) {
        let parser = FaultParser(ecuId: "airbag", layoutId: nil, catalog: VehicleDefinition.kangoo.faultCatalog)
        let faults = Hex.bytes(data).flatMap { parser.parse($0, format: .kwp) }
        #expect(faults?.count == count)
    }

    @Test func namesTheBitsOfTheStatus() {
        let set = FaultStatusBit.allCases.filter { $0.isSet(in: 0x29) }
        #expect(set == [.testFailed, .confirmed, .failedSinceClear])
    }

    @Test func reportsWhatEachComputerSaid() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting([
                "031902AF": "7EC055902FF0560AAAA",
                "031902FF": "763037F1922AAAAAAAA",
            ])
            #expect(try await reader(harness, session).read(harness.definition[ecu: "evc"]) == .unreadable)
            #expect(try await reader(harness, session).read(harness.definition[ecu: "cluster"]) == .refused(.conditionsNotCorrect))
            #expect(try await reader(harness, session).read(harness.definition[ecu: "tpms"]) == .noAnswer)
        }
    }

    @Test func scansEveryComputer() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let progress = Mutex<[ScanProgress]>([])
            let report = try await reader(harness).scan(variant: .ze33) { step in progress.withLock { $0.append(step) } }
            let ecus = harness.definition.ecus.map(\.id)
            #expect(progress.withLock(\.self) == ecus.enumerated().map {
                ScanProgress(done: $0.offset, total: ecus.count, ecuId: $0.element)
            })
            #expect(report.entries.map(\.ecu.id) == ecus)
            #expect(report.faults.map(\.id) == ["evc P0560-16", "bcb P066D-16"])
            #expect(report.entries.filter { $0.result == .noAnswer }.map(\.ecu.id) == ["lbc2", "tpms"])
            #expect(report.entries.count { $0.result == .none } == ecus.count - 4)
            #expect(report.odometer == 48213)
        }
    }

    @Test func endsTheScanWhenTheLinkBreaks() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting(["0322700F": nil])
            await #expect(throws: SessionError.disconnected) { try await reader(harness, session).scan(variant: .ze33) }
        }
    }

    @Test func writesTheReport() throws {
        let definition = VehicleDefinition.kangoo
        let fault = try #require(FaultParser(ecuId: "evc", layoutId: nil, catalog: definition.faultCatalog)
            .parse(bytes("FF05601629"), format: .uds)?.first)
        let unnamed = try #require(FaultParser(ecuId: "evc", layoutId: nil, catalog: definition.faultCatalog)
            .parse(bytes("FFFFFE0008"), format: .uds)?.first)
        let report = FaultReport(
            date: Date(timeIntervalSince1970: 1_767_000_000), variant: .ze33, variantName: "Kangoo Z.E. 33", isDemo: false,
            odometer: 48213, entries: [
                .init(ecu: definition[ecu: "evc"], result: .faults([fault, unnamed])),
                .init(ecu: definition[ecu: "cluster"], result: .none),
                .init(ecu: definition[ecu: "tpms"], result: .noAnswer),
                .init(ecu: definition[ecu: "abs"], result: .refused(.conditionsNotCorrect)),
                .init(ecu: definition[ecu: "airbag"], result: .unreadable),
            ]
        )
        let utc = try #require(TimeZone(identifier: "UTC"))
        func name(_ id: String, _ language: AppLanguage) -> String { definition[ecu: id].name.text(in: language) }
        #expect(report.text(.en, timeZone: utc) == """
            ZE Pilot fault report
            2025-12-29 09:20
            Kangoo Z.E. 33
            Odometer: 48213 km

            \(name("evc", .en))
            - P0560-16 \(fault.title!.en), \(fault.failure!.en) (present now, stored)
            - U3FFE-00 no published description\(unnamed.failure.map { ", " + $0.en } ?? "") (stored)

            \(name("cluster", .en)): no fault

            \(name("tpms", .en)): no answer

            \(name("abs", .en)): refused (22)

            \(name("airbag", .en)): answer not understood

            """)
        let french = report.text(.fr, timeZone: utc)
        #expect(french.contains("Compteur\u{A0}: 48213 km\n"))
        #expect(french.contains("- P0560-16 \(fault.title!.fr), \(fault.failure!.fr) (présent, mémorisé)\n"))
        #expect(french.contains("\(name("abs", .fr))\u{A0}: refus (22)\n"))
    }

    /// Simulated faults must not pass for those of a real van.
    @Test func saysThatTheVanIsSimulated() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let demo = try await reader(harness).scan(variant: .ze33, isDemo: true)
            #expect(demo.text(.en).contains("\nKangoo Z.E. 33 (Demo)\n"))
            #expect(demo.text(.fr).contains("\nKangoo Z.E. 33 (Démo)\n"))
            #expect(try await reader(harness).scan(variant: .ze33).text(.en).contains("\nKangoo Z.E. 33\n"))
        }
    }
}
