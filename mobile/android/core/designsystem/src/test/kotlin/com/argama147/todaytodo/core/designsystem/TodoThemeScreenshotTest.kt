package com.argama147.todaytodo.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * スクリーンショットテストの見本。アプリの配色を、ライトとダークで確かめる。
 *
 * Robolectric が JUnit 5 に対応していないので、このテストだけは JUnit 4 で書く（@Test は org.junit.Test）。
 */
@RunWith(RobolectricTestRunner::class)
class TodoThemeScreenshotTest {
    @Test
    fun light() = capture("todo_theme_light", darkTheme = false)

    @Test
    fun dark() = capture("todo_theme_dark", darkTheme = true)

    private fun capture(name: String, darkTheme: Boolean) = captureRoboImage("$name.png") {
        TodoTheme(darkTheme = darkTheme, dynamicColor = false) { ThemeSample() }
    }
}

@Composable
private fun ThemeSample() {
    Surface {
        Column(
            modifier = Modifier.width(320.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("今日のタスク", style = MaterialTheme.typography.headlineSmall)
            Card {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("牛乳を買う", style = MaterialTheme.typography.titleMedium)
                    Text("12月24日", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("期限切れ", color = MaterialTheme.colorScheme.error)
                }
            }
            Button(onClick = {}) { Text("追加") }
            OutlinedButton(onClick = {}) { Text("元に戻す") }
        }
    }
}
