import UIKit

/// Root tab container on the native tab bar: the floating Liquid Glass
/// capsule that minimizes on scroll, with the split native search tab.
/// Each tab owns a chromeless navigation controller so screens draw their
/// own headers.
final class MainTabBarController: UITabBarController, UITabBarControllerDelegate {
    override func viewDidLoad() {
        super.viewDidLoad()
        delegate = self
        view.backgroundColor = InkColor.bgApp
        tabBar.tintColor = InkColor.accentText
        tabBar.unselectedItemTintColor = InkColor.textSecondary
        tabBarMinimizeBehavior = .onScrollDown

        tabs = MainTab.allCases.map { tab in
            switch tab {
            case .search:
                return UISearchTab { _ in Self.screen(for: tab) }
            default:
                return UITab(
                    title: tab.title,
                    image: UIImage(systemName: tab.symbol),
                    identifier: tab.rawValue
                ) { _ in Self.screen(for: tab) }
            }
        }
    }

    // A tab switch is a benchmark interval: from the tap until the frame
    // showing the new tab is on screen.
    func tabBarController(_ tabBarController: UITabBarController, shouldSelectTab tab: UITab) -> Bool {
        if tab !== selectedTab { PerfSignposts.begin(.tabSwitch) }
        return true
    }

    func tabBarController(_ tabBarController: UITabBarController, didSelectTab selectedTab: UITab, previousTab: UITab?) {
        PerfSignposts.endAfterNextFrame(.tabSwitch)
    }

    private static func screen(for tab: MainTab) -> UIViewController {
        let screen: UIViewController
        switch tab {
        case .tonight: screen = TonightViewController()
        case .library: screen = LibraryViewController()
        case .search: screen = SearchViewController()
        case .stats: screen = StatsViewController()
        }
        return RootNavigationController(rootViewController: screen)
    }

    /// Programmatic tab selection (deep links, debug routes). By tab
    /// object, not index: the search tab is positioned separately from the
    /// ordinary tabs, so indexes don't line up with `allCases`.
    func select(_ tab: MainTab) {
        loadViewIfNeeded()
        selectedTab = tabs.first {
            $0.identifier == tab.rawValue || (tab == .search && $0 is UISearchTab)
        }
    }
}
