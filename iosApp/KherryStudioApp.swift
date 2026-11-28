import KherryKit
import SwiftUI

@main
struct KherryStudioApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea(.container)
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainKt.makeMainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
