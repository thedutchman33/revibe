import SwiftUI
import Shared

@main
struct RevibeApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeContainer()
                .ignoresSafeArea()
                .onOpenURL { url in
                    // Supabase OAuth returns through revibe://auth-callback.
                    IosOAuthBridge.shared.deliver(url: url.absoluteString)
                }
        }
    }
}

struct ComposeContainer: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        IosRootKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
