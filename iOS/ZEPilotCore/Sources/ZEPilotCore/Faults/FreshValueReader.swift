/// Asks the van for one value on the spot, for decisions that a value of a few seconds ago must not make.
struct FreshValueReader {
    let session: ElmSession
    let definition: VehicleDefinition

    /// Nil when the van does not answer or has no value. Only uses requests that every version of
    /// the computer answers the same way.
    func read(_ signalId: String) async throws -> Double? {
        for request in definition.requests where request.layoutId == nil {
            guard request.signals.contains(where: { $0.id == signalId }), let ecu = definition.ecu(request.ecuId) else { continue }
            do {
                guard case .positive(let data) = try await session.request(ecu, request.send),
                      let found = request.decode(data)?.first(where: { $0.id == signalId }) else { continue }
                return found.value
            } catch let error as SessionError where error.leavesAdapterUsable {
                continue
            }
        }
        return nil
    }
}
