import SwiftUI
import UIKit

@main
struct WildKTVApp: App {
    @StateObject private var vm = KtvViewModel()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            MainView(vm: vm)
                .preferredColorScheme(vm.isLightTheme ? .light : .dark)
                .onAppear {
                    UIApplication.shared.isIdleTimerDisabled = true
                }
                .onChange(of: scenePhase) { newPhase in
                    switch newPhase {
                    case .active:
                        UIApplication.shared.isIdleTimerDisabled = true
                        vm.refreshLocalLibrary()
                        vm.refreshHostIps()
                    case .background, .inactive:
                        vm.handleBackgrounded()
                    @unknown default:
                        break
                    }
                }
        }
    }
}
