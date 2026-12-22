package cz.majkey.pocasicesko

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cz.majkey.pocasicesko.notification.OfficialWarningNotifications
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NotificationTapTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun warningTapOpensTheSheetInTheScreenThatIsAlreadyOpen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".debug"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var title = ""
            scenario.onActivity { title = it.getString(R.string.warnings_title) }
            fun sheets() = compose.onAllNodesWithText(title).fetchSemanticsNodes().size
            val before = sheets()
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(OfficialWarningNotifications.EXTRA_SHOW_WARNINGS, true))
            compose.waitUntil(10_000) { sheets() > before }
            compose.runOnIdle {
                val open = Stage.entries.filter { it != Stage.DESTROYED }
                    .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }
                assertEquals(1, open.count { it is MainActivity })
            }
        }
    }
}
