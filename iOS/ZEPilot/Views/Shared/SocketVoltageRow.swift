import SwiftUI
import ZEPilotCore

/// The voltage the adapter measures at the socket, asked again while it is on screen. The van is not asked.
struct SocketVoltageRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    /// Nil when the adapter did not answer.
    @State private var voltage: Double?

    var body: some View {
        let connection = model.connection
        LabeledContent("Voltage at the socket") {
            Text(voltage.map { formatter.format($0, unit: "V", decimals: 1).text } ?? ValueFormatter.nothing).monospacedDigit()
        }
        .task(id: connection.canAskAdapter) {
            voltage = nil
            // Often enough to see the charge of the 12 V battery change, without slowing the rest.
            while !Task.isCancelled, connection.canAskAdapter {
                voltage = try? await connection.exclusive { try await $0.readVoltage() }
                try? await Task.sleep(for: .seconds(5))
            }
        }
    }
}
