// Voice2Issue Rust Desktop 入口（eframe）。UI 與邏輯在 shared crate。
fn main() -> eframe::Result {
    let options = eframe::NativeOptions {
        viewport: eframe::egui::ViewportBuilder::default().with_inner_size([520.0, 760.0]),
        ..Default::default()
    };
    eframe::run_native(
        "Voice2Issue (Rust)",
        options,
        Box::new(|cc| {
            shared::install_cjk_font(&cc.egui_ctx);
            Ok(Box::new(shared::Voice2IssueApp::new()))
        }),
    )
}
