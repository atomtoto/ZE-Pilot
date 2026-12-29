import SwiftUI

extension View {
    /// Larger, the numbers of the axes would cover each other. The same values are written beside the chart.
    func chartTextSize() -> some View { dynamicTypeSize(...DynamicTypeSize.xxLarge) }

    /// Larger, a bar that stays on screen would leave no room for what scrolls behind it.
    func barTextSize() -> some View { dynamicTypeSize(...DynamicTypeSize.accessibility1) }
}

extension DynamicTypeSize {
    /// Values are on the right of their name, or under it with the largest texts.
    var valueAlignment: HorizontalAlignment { isAccessibilitySize ? .leading : .trailing }
}
