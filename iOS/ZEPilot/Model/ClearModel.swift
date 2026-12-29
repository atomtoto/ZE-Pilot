import Foundation
import ZEPilotCore

/// Clears the fault codes of one computer, one step after the other. The engine alone decides
/// whether it may be done.
@Observable final class ClearModel {
    enum Step {
        case introduction, checking
        case checked(ClearPreparation)
        case clearing
        case done(ClearResult)
    }

    let ecu: EcuDefinition
    private(set) var step = Step.introduction
    private(set) var problem: LocalizedStringResource?

    @ObservationIgnored private let definition: VehicleDefinition
    @ObservationIgnored private let connection: VehicleConnection
    @ObservationIgnored private let faults: FaultsModel

    init(ecu: EcuDefinition, definition: VehicleDefinition, connection: VehicleConnection, faults: FaultsModel) {
        self.ecu = ecu
        self.definition = definition
        self.connection = connection
        self.faults = faults
    }

    var isBusy: Bool {
        switch step {
        case .checking, .clearing: true
        case .introduction, .checked, .done: false
        }
    }

    var authorization: ClearAuthorization? {
        if case .checked(let preparation) = step { preparation.authorization } else { nil }
    }

    func check() async {
        problem = nil
        step = .checking
        do {
            step = .checked(try await connection.exclusive { [definition, ecu, clock = connection.clock] session in
                try await FaultClearer(session: session, definition: definition, clock: clock).prepare(ecu)
            })
        } catch {
            fail(error)
        }
    }

    /// Call it only once the owner confirmed.
    func clear(_ authorization: ClearAuthorization) async {
        problem = nil
        step = .clearing
        do {
            let result = try await connection.exclusive { [definition, clock = connection.clock] session in
                try await FaultClearer(session: session, definition: definition, clock: clock).clear(authorization)
            }
            faults.update(ecu.id, to: result.remaining)
            step = .done(result)
        } catch is CancellationError {
            // The app left the screen meanwhile: only a new scan tells what the computer holds.
            step = .done(.unconfirmed)
        } catch {
            fail(error)
        }
    }

    private func fail(_ error: any Error) {
        step = .introduction
        problem = switch error {
        case ClearError.vanMayBeMoving: "The van may be moving. Nothing was sent."
        case ClearError.expired, ClearError.alreadyUsed, ClearError.otherConnection: "The checks are too old. Check the van again."
        case ClearError.notOffered: "ZE Pilot never clears the codes of this computer. Leave that to a garage."
        default: error.exchangeMessage
        }
    }
}
