package com.argama147.todaytodo.core.designsystem

import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

private const val MAX_COUNT = 99

/**
 * タブの件数。0件は何も出さず、100件からは「99+」にする（Q22）。
 *
 * @param urgent 期限切れだけ true。目立つ赤にする（Q23）
 */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier, urgent: Boolean = false) {
    if (count <= 0) return
    val colors = MaterialTheme.colorScheme
    Badge(
        modifier = modifier,
        containerColor = if (urgent) colors.error else colors.secondaryContainer,
        contentColor = if (urgent) colors.onError else colors.onSecondaryContainer,
    ) {
        Text(if (count > MAX_COUNT) "$MAX_COUNT+" else count.toString())
    }
}
