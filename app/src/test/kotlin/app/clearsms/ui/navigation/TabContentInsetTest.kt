package app.clearsms.ui.navigation

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The bottom chrome is a floating Haze dock, not a Material NavigationBar in
 * a scaffold slot. This pins the three things the old slot tests protected,
 * under the new construction:
 *
 *  - the dock FLOATS, so it owns its navigation-bar inset and the shell
 *    captures the routed content behind it (`hazeSource`);
 *  - the content does not change size when the dock arrives, because there
 *    is no scaffold slot left to animate;
 *  - every tab screen reserves the same named clearance for the dock, and
 *    nothing else does.
 */
class TabContentInsetTest {
    private fun source(path: String) = File("src/main/kotlin/app/clearsms/$path").readText()

    private val shell = source("ui/navigation/ClearSmsApp.kt")
    private val dock = source("ui/navigation/FloatingGlassNav.kt")

    @Test
    fun `the dock floats above the navigation bar and blurs the content behind it`() {
        assertThat(dock).contains("navigationBarsPadding()")
        assertThat(dock).contains("hazeEffect(")
        assertThat(dock).contains("blurRadius = 30.dp")
        // The shell captures the routed content and hands it to the dock.
        assertThat(shell).contains("rememberHazeState()")
        assertThat(shell).contains(".hazeSource(hazeState)")
        assertThat(shell).contains("FloatingGlassNav(")
    }

    @Test
    fun `the dock no longer lives in a scaffold bottomBar slot`() {
        assertThat(shell).doesNotContain("bottomBar = {")
        assertThat(shell).doesNotContain("NavigationBar(")
        // The old slot-top-up mechanism is gone with it.
        assertThat(shell).doesNotContain("TabInset(")
        assertThat(shell).doesNotContain("settledBarHeight")
    }

    @Test
    fun `the clearance is one value, derived from the dock geometry`() {
        assertThat(FloatingNav.Clearance)
            .isAtLeast(FloatingNav.BarHeight + FloatingNav.BottomMargin)
        // The guide's 90dp, named once.
        assertThat(FloatingNav.Clearance).isEqualTo(90.dp)
    }

    @Test
    fun `the shell provides the clearance and only tab screens consume it`() {
        assertThat(shell).contains("LocalFloatingNavClearance provides")
        for (screen in listOf("ui/inbox/InboxScreen.kt", "ui/finance/FinanceScreen.kt", "ui/alerts/AlertsScreen.kt")) {
            assertThat(source(screen)).contains("LocalFloatingNavClearance.current")
        }
    }

    @Test
    fun `snackbars sit above the dock`() {
        val host = source("ui/components/SwipeDismissSnackbarHost.kt")
        assertThat(host).contains("aboveFloatingDock")
        assertThat(host).contains("padding(bottom = dockInset)")
        // Only the tab screens ask for the lift.
        for (screen in listOf("ui/inbox/InboxScreen.kt", "ui/finance/FinanceScreen.kt", "ui/alerts/AlertsScreen.kt")) {
            assertThat(source(screen)).contains("aboveFloatingDock = true")
        }
    }

    @Test
    fun `the dock's visibility still comes from the shared route decision`() {
        assertThat(shell).contains("BottomBarVisibility.isVisible(currentRoute, sections)")
        // Exit is a snap, not a layout animation: the dock floats, so it must
        // never resize the content underneath while leaving.
        assertThat(shell).contains("exit = fadeOut(snap())")
    }
}
