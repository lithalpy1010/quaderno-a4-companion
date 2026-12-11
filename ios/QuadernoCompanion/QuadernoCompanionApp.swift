import SwiftUI
import BackgroundTasks

@main
struct QuadernoCompanionApp: App {
    @StateObject private var vm = QuadernoViewModel()

    init() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: "com.quaderno.companion.autosync", using: nil) { task in
            guard let refreshTask = task as? BGAppRefreshTask else { return }
            let settings = SettingsStore.shared
            let work = Task {
                _ = try? await CloudSyncEngine.runSync(settings: settings, dryRun: false) { _ in }
                refreshTask.setTaskCompleted(success: true)
            }
            refreshTask.expirationHandler = { work.cancel() }
        }
    }

    var body: some Scene {
        WindowGroup {
            MainTabView(vm: vm)
                .preferredColorScheme(.light)
                .onOpenURL { url in
                    vm.handleIncomingURL(url)
                }
        }
    }
}
