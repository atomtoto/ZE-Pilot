import Testing
import ZEPilotCore
@testable import ZEPilot

/// What can be checked without an adapter: Bluetooth does not exist in the simulator.
struct BluetoothTests {
    @Test func neverWaitsBeforeTheFirstWrite() async throws {
        let gate = WriteGate()
        // Waiting would only end with the timeout: iOS says nothing before it was given a write.
        let time = try await ContinuousClock().measure {
            try await gate.pass(hasRoom: false, within: .seconds(10))
            gate.close()
            try await gate.pass(hasRoom: false, within: .seconds(10))
        }
        #expect(time < .seconds(5))
    }

    @Test func waitsForRoomAfterwards() async throws {
        let gate = WriteGate()
        try await gate.pass(hasRoom: true, within: .seconds(3600))
        try await gate.pass(hasRoom: true, within: .seconds(3600))
        var hasPassed = false
        let write = Task {
            try await gate.pass(hasRoom: false, within: .seconds(3600))
            hasPassed = true
        }
        try await Task.sleep(for: .milliseconds(50))
        #expect(!hasPassed)
        gate.open()
        try await write.value
        #expect(hasPassed)
    }

    @Test func writesAnywayWhenNothingSaysThatThereIsRoom() async throws {
        let gate = WriteGate()
        try await gate.pass(hasRoom: true, within: .milliseconds(20))
        try await gate.pass(hasRoom: false, within: .milliseconds(20))
    }

    @Test func stopsWaitingWhenTheLinkIsLost() async throws {
        let gate = WriteGate()
        try await gate.pass(hasRoom: true, within: .seconds(3600))
        let write = Task { try await gate.pass(hasRoom: false, within: .seconds(3600)) }
        try await Task.sleep(for: .milliseconds(50))
        gate.close()
        await #expect(throws: SessionError.disconnected) { try await write.value }
    }

    @Test(arguments: [
        ("IOS-Vlink", true, ConnectionProblem.silent), ("IOS-Vlink", false, .notAnAdapter), ("Headphones", true, .notAnAdapter),
    ])
    func knowsASilentAdapterFromAnotherDevice(name: String, hasCandidates: Bool, problem: ConnectionProblem) throws {
        let names = try VehicleLibrary.load().adapters.names
        #expect(BluetoothLink.problem(name: name, hasCandidates: hasCandidates, names: names) == problem)
    }
}
