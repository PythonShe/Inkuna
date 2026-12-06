import UIKit

/// Floating glass chrome surface: Liquid Glass standing in for the design's
/// `color-mix(bg-raised 90%, transparent)` + backdrop blur.
///
/// The view is non-interactive: embed it as the background layer of a
/// control so touches fall through to the control itself (which carries the
/// press feedback).
final class InkGlassView: UIView {
    private let effectView: UIVisualEffectView
    private let fixedCornerRadius: CGFloat?

    /// - Parameter cornerRadius: fixed corner radius, or `nil` for a capsule.
    init(cornerRadius: CGFloat? = nil) {
        fixedCornerRadius = cornerRadius
        effectView = UIVisualEffectView(effect: UIGlassEffect())
        super.init(frame: .zero)

        isUserInteractionEnabled = false
        // Glass ignores layer.cornerRadius; shape it via the corner
        // configuration instead.
        if let cornerRadius {
            effectView.cornerConfiguration = .uniformCorners(radius: .fixed(cornerRadius))
        } else {
            effectView.cornerConfiguration = .capsule()
        }
        effectView.translatesAutoresizingMaskIntoConstraints = false
        addSubview(effectView)
        NSLayoutConstraint.activate([
            effectView.leadingAnchor.constraint(equalTo: leadingAnchor),
            effectView.trailingAnchor.constraint(equalTo: trailingAnchor),
            effectView.topAnchor.constraint(equalTo: topAnchor),
            effectView.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])

        installInkShadow(.md)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        // An explicit path keeps the shadow off the offscreen-render path:
        // without one, Core Animation re-derives it from the alpha channel
        // of a blurred backdrop — per frame, per surface, exactly while a
        // page is moving underneath the chrome.
        layer.shadowPath = bounds.isEmpty ? nil : UIBezierPath(
            roundedRect: bounds,
            cornerRadius: fixedCornerRadius ?? bounds.height / 2
        ).cgPath
    }
}
