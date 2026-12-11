import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Full-screen immersive Live Color Monitor for Quaderno A4 Gen 2 on iPhone & iPad.
/// Single sleek top icon-only bar (7 icons):
/// 1. 局部放大 (1x -> 2x -> 3.5x -> 1x)
/// 2. 全螢幕 (resets zoom/pan if zoomed, hides status bar & toolbar edge-to-edge)
/// 3. 旋轉 90° (0° / 90° / 180° / 270° with clean aspect-fit)
/// 4. 暫停／繼續
/// 5. 儲存彩色 PNG
/// 6. 選擇儲存資料夾
/// 7. 跳出
struct LiveColorMonitorView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.scenePhase) private var scenePhase

    @State private var showControls = true
    @State private var isFullscreen = false
    @State private var rotationDegrees = 0
    @State private var scale: CGFloat = 1.0
    @State private var lastScale: CGFloat = 1.0
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero

    @State private var showFolderPicker = false
    @State private var pendingSaveAfterPick = false
    @State private var inlineBanner: String? = nil

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color(red: 0.055, green: 0.063, blue: 0.071)
                    .ignoresSafeArea()

                // Live Quaderno full-color canvas with pinch-zoom, drag, double-tap reset, single-tap hide toolbar
                Group {
                    if let img = vm.liveMonitorImage {
                        let rotated90 = (rotationDegrees % 180) != 0
                        let baseFitScale: CGFloat = {
                            guard rotated90, img.size.width > 0, img.size.height > 0 else { return 1.0 }
                            let imgRatio = img.size.width / img.size.height
                            let boxRatio = geo.size.width / max(1, geo.size.height)
                            let drawnW = imgRatio > boxRatio ? geo.size.width : geo.size.height * imgRatio
                            let drawnH = imgRatio > boxRatio ? geo.size.width / imgRatio : geo.size.height
                            return min(geo.size.width / max(1, drawnH), geo.size.height / max(1, drawnW))
                        }()

                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .frame(width: geo.size.width, height: geo.size.height)
                            .rotationEffect(.degrees(Double(rotationDegrees)))
                            .scaleEffect(baseFitScale * scale)
                            .offset(offset)
                    } else {
                        VStack(spacing: 12) {
                            ProgressView()
                                .tint(Color(red: 0.13, green: 0.77, blue: 0.37))
                                .scaleEffect(1.3)
                            Text(vm.liveMonitorStatusText.isEmpty ? L10n.t("正在連線 Quaderno...") : L10n.translateDynamic(vm.liveMonitorStatusText))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.white)
                        }
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    MagnificationGesture()
                        .onChanged { value in
                            scale = min(6.0, max(1.0, lastScale * value))
                            if scale <= 1.01 { offset = .zero; lastOffset = .zero }
                        }
                        .onEnded { _ in
                            lastScale = scale
                        }
                        .simultaneously(with:
                            DragGesture()
                                .onChanged { value in
                                    guard scale > 1.02 else { return }
                                    let maxX = geo.size.width * (scale - 1) / 2
                                    let maxY = geo.size.height * (scale - 1) / 2
                                    offset = CGSize(
                                        width: min(maxX, max(-maxX, lastOffset.width + value.translation.width)),
                                        height: min(maxY, max(-maxY, lastOffset.height + value.translation.height))
                                    )
                                }
                                .onEnded { _ in lastOffset = offset }
                        )
                )
                .onTapGesture(count: 2) {
                    withAnimation(.easeOut(duration: 0.2)) {
                        scale = 1.0
                        lastScale = 1.0
                        offset = .zero
                        lastOffset = .zero
                    }
                }
                .onTapGesture(count: 1) {
                    withAnimation(.easeInOut(duration: 0.18)) {
                        showControls.toggle()
                    }
                }

                // Inline save confirmation toast
                if let banner = inlineBanner {
                    VStack {
                        Spacer()
                        Text(L10n.translateDynamic(banner))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 9)
                            .background(AppPalette.selectedGreen.opacity(0.95))
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .padding(.bottom, 28)
                    }
                    .transition(.opacity)
                }

                // Single top icon-only bar (7 icons)
                if showControls {
                    VStack {
                        HStack(spacing: 0) {
                            // 1. 局部放大
                            iconBtn(
                                systemName: "plus.magnifyingglass",
                                active: scale > 1.05
                            ) {
                                withAnimation(.easeOut(duration: 0.2)) {
                                    if scale < 1.5 { scale = 2.0 }
                                    else if scale < 3.0 { scale = 3.5 }
                                    else { scale = 1.0; offset = .zero; lastOffset = .zero }
                                    lastScale = scale
                                }
                            }
                            Spacer()
                            // 2. 全螢幕 (resets zoom/pan if zoomed, enters edge-to-edge fullscreen immediately)
                            iconBtn(
                                systemName: (isFullscreen && scale <= 1.05) ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                                active: isFullscreen && scale <= 1.05
                            ) {
                                let zoomed = scale > 1.05 || offset != .zero
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    if zoomed {
                                        scale = 1.0
                                        lastScale = 1.0
                                        offset = .zero
                                        lastOffset = .zero
                                        isFullscreen = true
                                        showControls = false
                                    } else {
                                        isFullscreen.toggle()
                                        if isFullscreen { showControls = false }
                                    }
                                }
                            }
                            Spacer()
                            // 3. 旋轉 90°
                            iconBtn(
                                systemName: "rotate.right",
                                active: rotationDegrees != 0
                            ) {
                                withAnimation(.easeOut(duration: 0.2)) {
                                    rotationDegrees = (rotationDegrees + 90) % 360
                                    scale = 1.0; lastScale = 1.0
                                    offset = .zero; lastOffset = .zero
                                }
                            }
                            Spacer()
                            // 4. 暫停／繼續
                            iconBtn(
                                systemName: vm.liveMonitorPausedByUser ? "play.fill" : "pause.fill",
                                active: vm.liveMonitorPausedByUser
                            ) {
                                vm.toggleLiveMonitorPause()
                            }
                            Spacer()
                            // 5. 儲存彩色圖檔
                            iconBtn(
                                systemName: "arrow.down.to.line",
                                active: true
                            ) {
                                if vm.liveMonitorImage == nil {
                                    showBanner(L10n.t("尚未取得畫面，請稍候再儲存"))
                                } else if vm.monitorSaveFolderName.isEmpty {
                                    pendingSaveAfterPick = true
                                    showFolderPicker = true
                                } else {
                                    vm.saveLiveMonitorFrame(rotationDegrees: rotationDegrees) { msg in
                                        showBanner(msg)
                                    }
                                }
                            }
                            Spacer()
                            // 6. 選擇儲存資料夾
                            iconBtn(systemName: "folder", active: false) {
                                pendingSaveAfterPick = false
                                showFolderPicker = true
                            }
                            Spacer()
                            // 7. 跳出
                            iconBtn(systemName: "xmark", active: false) {
                                vm.stopLiveColorMonitor()
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                        .background(Color(red: 0.067, green: 0.075, blue: 0.090).opacity(0.84))
                        Spacer()
                    }
                    .transition(.opacity)
                }
            }
        }
        .statusBarHidden(isFullscreen)
        .persistentSystemOverlays(isFullscreen ? .hidden : .automatic)
        .onAppear {
            // (1) Keep screen permanently awake while Live Color Monitor is open
            UIApplication.shared.isIdleTimerDisabled = true
            vm.setLiveMonitorForeground(true)
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            vm.stopLiveColorMonitor()
        }
        .onChange(of: scenePhase) { newPhase in
            // (7) Automatic background power-saving when switching apps or locking screen
            switch newPhase {
            case .active:
                UIApplication.shared.isIdleTimerDisabled = true
                vm.setLiveMonitorForeground(true)
            case .inactive, .background:
                UIApplication.shared.isIdleTimerDisabled = false
                vm.setLiveMonitorForeground(false)
            @unknown default:
                break
            }
        }
        .sheet(isPresented: $showFolderPicker) {
            DocumentPickerSheet(contentTypes: [.folder], allowsMultipleSelection: false) { urls in
                if let u = urls.first {
                    vm.setMonitorSaveFolderURL(u)
                    if pendingSaveAfterPick {
                        pendingSaveAfterPick = false
                        vm.saveLiveMonitorFrame(rotationDegrees: rotationDegrees, folderOverride: u) { msg in
                            showBanner(msg)
                        }
                    } else {
                        showBanner(L10n.tf("已更新儲存資料夾：{0}", u.lastPathComponent))
                    }
                } else {
                    pendingSaveAfterPick = false
                }
            }
        }
    }

    private func iconBtn(systemName: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 42, height: 42)
                .background(active ? AppPalette.selectedGreen : Color(red: 0.153, green: 0.165, blue: 0.188))
                .clipShape(Circle())
        }
    }

    private func showBanner(_ msg: String) {
        inlineBanner = msg
        Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if inlineBanner == msg { inlineBanner = nil }
        }
    }
}
