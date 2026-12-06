import InkunaCore
import UIKit

/// Shared scaffold for the tab screens: a vertical content stack in a
/// scroll view, page-margin gutters, and bottom clearance for the
/// floating tab bar.
class ScrollScreenViewController: UIViewController {
    let scrollView = UIScrollView()
    let contentStack = UIStackView()

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = InkColor.bgApp

        scrollView.alwaysBounceVertical = true
        scrollView.showsVerticalScrollIndicator = false
        scrollView.keyboardDismissMode = .interactive
        scrollView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(scrollView)

        // A tap on quiet space puts the keyboard away; the delegate keeps
        // taps on the text field itself from bouncing the keyboard.
        let tap = UITapGestureRecognizer(target: self, action: #selector(dismissKeyboard))
        tap.cancelsTouchesInView = false
        tap.delegate = self
        scrollView.addGestureRecognizer(tap)

        contentStack.axis = .vertical
        contentStack.translatesAutoresizingMaskIntoConstraints = false
        scrollView.addSubview(contentStack)

        NSLayoutConstraint.activate([
            scrollView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            scrollView.topAnchor.constraint(equalTo: view.topAnchor),
            scrollView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            contentStack.leadingAnchor.constraint(equalTo: scrollView.contentLayoutGuide.leadingAnchor, constant: InkSpacing.pageMargin),
            contentStack.trailingAnchor.constraint(equalTo: scrollView.contentLayoutGuide.trailingAnchor, constant: -InkSpacing.pageMargin),
            contentStack.topAnchor.constraint(equalTo: scrollView.contentLayoutGuide.topAnchor, constant: InkSpacing.space6),
            contentStack.bottomAnchor.constraint(equalTo: scrollView.contentLayoutGuide.bottomAnchor, constant: -InkSpacing.space8),
            contentStack.widthAnchor.constraint(equalTo: scrollView.frameLayoutGuide.widthAnchor, constant: -2 * InkSpacing.pageMargin),
        ])
    }

    @objc private func dismissKeyboard() {
        view.endEditing(true)
    }

    // MARK: Shared building blocks

    /// Screen-level display title (`--type-display`).
    func displayTitle(_ text: String) -> UILabel {
        let label = InkLabel()
        label.text = text
        label.font = InkFont.display
        label.textColor = InkColor.textDisplay
        label.numberOfLines = 0
        return label
    }

    /// In-screen section title (1.4rem serif).
    func sectionTitle(_ text: String) -> UILabel {
        let label = InkLabel()
        label.text = text
        label.font = InkFont.sectionTitle
        label.textColor = InkColor.textDisplay
        label.numberOfLines = 0
        return label
    }

    /// Uppercase tracked eyebrow (`--type-caption` + `--tracking-caps`).
    func eyebrowLabel(_ text: String) -> UILabel {
        let label = InkLabel()
        label.attributedText = InkFont.eyebrow(text)
        return label
    }

    /// Centered quiet empty-state message.
    func emptyStateLabel(_ text: String) -> UILabel {
        let label = InkLabel()
        label.text = text
        label.font = InkFont.reading()
        label.textColor = InkColor.textTertiary
        label.textAlignment = .center
        label.numberOfLines = 0
        return label
    }

    /// Empty-state message with vertical breathing room, for list bodies.
    func paddedEmptyState(_ text: String) -> UIView {
        let wrapper = UIStackView(arrangedSubviews: [emptyStateLabel(text)])
        wrapper.axis = .vertical
        wrapper.isLayoutMarginsRelativeArrangement = true
        wrapper.layoutMargins = UIEdgeInsets(top: InkSpacing.space12, left: 0, bottom: InkSpacing.space12, right: 0)
        return wrapper
    }

    /// Horizontal cover shelf ("On the nightstand", "New this week").
    func shelfRow(publications: [Publication]) -> UIView {
        let shelfScroll = UIScrollView()
        shelfScroll.showsHorizontalScrollIndicator = false
        shelfScroll.clipsToBounds = false

        let shelf = UIStackView()
        shelf.axis = .horizontal
        shelf.spacing = InkSpacing.space4
        shelf.alignment = .top
        shelf.translatesAutoresizingMaskIntoConstraints = false
        shelfScroll.addSubview(shelf)

        for publication in publications {
            let item = ShelfBookView(publication: publication)
            item.onOpen = { [weak self] publication in self?.openBook(publication) }
            shelf.addArrangedSubview(item)
        }

        NSLayoutConstraint.activate([
            shelf.leadingAnchor.constraint(equalTo: shelfScroll.contentLayoutGuide.leadingAnchor),
            shelf.trailingAnchor.constraint(equalTo: shelfScroll.contentLayoutGuide.trailingAnchor),
            shelf.topAnchor.constraint(equalTo: shelfScroll.contentLayoutGuide.topAnchor),
            shelf.bottomAnchor.constraint(equalTo: shelfScroll.contentLayoutGuide.bottomAnchor),
            shelfScroll.heightAnchor.constraint(equalTo: shelf.heightAnchor),
        ])
        return shelfScroll
    }

    /// Full-page destinations slide the native tab bar away.
    func openBook(_ publication: Publication) {
        let detail = BookDetailViewController(publication: publication)
        detail.hidesBottomBarWhenPushed = true
        navigationController?.pushViewController(detail, animated: true)
    }
}

extension ScrollScreenViewController: UIGestureRecognizerDelegate {
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        // Tapping into a text field must focus it, not fight the dismissal.
        var view = touch.view
        while let current = view {
            if current is UITextField { return false }
            view = current.superview
        }
        return true
    }
}
