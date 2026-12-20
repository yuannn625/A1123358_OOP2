package tests;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;
import ui.LoginFrame;

/** 只驗證正式 Swing 啟動入口可在具備桌面的環境建立與釋放。 */
public final class GuiSmokeTest {
    private GuiSmokeTest() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            System.out.println("GUI_SMOKE_SKIPPED_HEADLESS=true");
            return;
        }
        AtomicBoolean created = new AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> {
            LoginFrame frame = new LoginFrame();
            frame.setVisible(true);
            created.set(frame.isDisplayable() && frame.isVisible());
            frame.dispose();
        });
        if (!created.get()) {
            throw new AssertionError("LoginFrame 未成功建立");
        }
        System.out.println("GUI_SMOKE_PASSED=true");
    }
}
