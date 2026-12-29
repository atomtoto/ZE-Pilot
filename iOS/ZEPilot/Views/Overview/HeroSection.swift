import SwiftUI
import ZEPilotCore

/// The van with its charge, or the way to connect to it.
struct HeroSection: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accent) private var accent

    var body: some View {
        Section {
            VStack {
                if model.connection.hasSession { ChargeHero() } else { ConnectHero() }
            }
            .padding(20)
            .frame(maxWidth: .infinity)
            .background(LinearGradient(colors: accent.hero, startPoint: .top, endPoint: .bottom))
            .listRowInsets(EdgeInsets())
        }
    }
}

private struct ConnectHero: View {
    @Environment(AppModel.self) private var model
    @Environment(Navigation.self) private var navigation

    var body: some View {
        let problem = model.connection.problem
        VStack(spacing: 12) {
            VanImage().frame(maxWidth: 260)
            VStack(spacing: 6) {
                Text(problem?.title ?? "Connect your adapter").font(.title2.bold())
                Text(problem?.help ?? "Live values appear here once ZE Pilot is connected to the van.")
                    .foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.center)
            .accessibilityElement(children: .combine)
            Button("Connect") { navigation.sheet = .connection }
                .buttonStyle(.accentProminent)
                .controlSize(.large)
                .padding(.top, 4)
        }
    }
}

private struct ChargeHero: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        // Side by side, the largest texts would leave no room for the van.
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 24))
        VStack(alignment: .leading, spacing: 16) {
            layout {
                VStack(alignment: .leading, spacing: 8) {
                    ActivityLine(activity: model.connection.activity)
                    ChargeNumber(store: model.connection.values[SignalID.soc])
                    RangeLine(store: model.connection.values[SignalID.range])
                }
                .layoutPriority(1)
                VanImage()
                    .frame(maxWidth: 224)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            ChargeBar(
                charge: model.connection.values[SignalID.soc].value, isCharging: model.connection.activity == .charging
            )
        }
    }
}

private struct VanImage: View {
    var body: some View {
        Image(.van)
            .resizable()
            .scaledToFit()
            .background(alignment: .bottom) {
                Ellipse()
                    .fill(.black.opacity(0.28))
                    .frame(height: 16)
                    .blur(radius: 10)
                    .padding(.horizontal, 24)
            }
            .accessibilityHidden(true)
    }
}

private struct ActivityLine: View {
    let activity: VehicleActivity

    var body: some View {
        Label { Text(activity.name) } icon: { Image(systemName: activity.symbol) }
            .labelStyle(.compact)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(activity == .charging ? AnyShapeStyle(.green) : AnyShapeStyle(.primary))
            .brightness(activity == .charging ? -0.12 : 0)
    }
}

private struct ChargeNumber: View {
    let store: ValueStore

    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    @ScaledMetric(relativeTo: .largeTitle) private var size = 56

    var body: some View {
        let formatted = model.library.signal(SignalID.soc).flatMap { signal in store.value.map { formatter.format($0, of: signal) } }
        HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text(formatted?.number ?? ValueFormatter.nothing)
                .font(.system(size: size, weight: .bold, design: .rounded))
                .monospacedDigit()
                .contentTransition(.numericText())
            if let unit = formatted?.unit {
                Text(unit).font(.title2.weight(.semibold)).foregroundStyle(.secondary)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.5)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Charge")
        .accessibilityValue(formatted.map { Text($0.text) } ?? Text(store.absence.message))
    }
}

private struct RangeLine: View {
    let store: ValueStore

    @Environment(AppModel.self) private var model

    var body: some View {
        if let signal = model.library.signal(SignalID.range) {
            VStack(alignment: .leading) {
                ValueText(store: store, signal: signal, showsReason: false).font(.title3.weight(.semibold))
                Text("Range").font(.subheadline).foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        }
    }
}

private struct ChargeBar: View {
    /// Percent, nil when it is not known.
    let charge: Double?
    let isCharging: Bool

    @Environment(\.accent) private var accent
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Capsule()
            .fill(.primary.opacity(0.12))
            .overlay {
                BarSegment(start: 0, end: (charge ?? 0) / 100)
                    .fill(isCharging ? .green : accent.line)
            }
            .clipShape(.capsule)
            .frame(height: 14)
            .animation(reduceMotion ? nil : .smooth, value: charge)
            .accessibilityHidden(true)
    }
}

/// The part of a bar between two fractions of its width.
@Animatable nonisolated struct BarSegment: Shape {
    var start: Double
    var end: Double

    func path(in rect: CGRect) -> Path {
        let low = min(max(min(start, end), 0), 1), high = min(max(max(start, end), 0), 1)
        return Path(roundedRect: CGRect(
            x: rect.minX + low * rect.width, y: rect.minY, width: (high - low) * rect.width, height: rect.height
        ), cornerRadius: rect.height / 2)
    }
}
