import UIKit

/// App-wide navigation container: chromeless (the screens draw their own
/// back affordances) but keeps the edge swipe-back gesture alive.
final class RootNavigationController: UINavigationController, UIGestureRecognizerDelegate {
    override func viewDidLoad() {
        super.viewDidLoad()
        setNavigationBarHidden(true, animated: false)
        interactivePopGestureRecognizer?.delegate = self
    }

    // Animated pushes and pops are benchmark intervals, until the
    // transition completes.
    override func pushViewController(_ viewController: UIViewController, animated: Bool) {
        if animated { PerfSignposts.begin(.navigationTransition) }
        super.pushViewController(viewController, animated: animated)
        if animated { endWithTransition() }
    }

    override func popViewController(animated: Bool) -> UIViewController? {
        if animated { PerfSignposts.begin(.navigationTransition) }
        let popped = super.popViewController(animated: animated)
        if animated { endWithTransition() }
        return popped
    }

    private func endWithTransition() {
        guard let coordinator = transitionCoordinator else {
            PerfSignposts.end(.navigationTransition)
            return
        }
        coordinator.animate(alongsideTransition: nil) { _ in PerfSignposts.end(.navigationTransition) }
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        viewControllers.count > 1
    }
}
