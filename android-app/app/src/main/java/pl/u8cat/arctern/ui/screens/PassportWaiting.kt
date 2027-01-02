package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Page [page] of [year]'s passport while its book is being worked out (the cache brings it up to date): the cover as it
 * is, any other page as a blank page of the passport's look with a small spinner.
 */
@Composable
internal fun PassportWaiting(page: Int, year: Int?, dark: Boolean) {
    if (page == 0) {
        PassportCover(Modifier.fillMaxWidth(0.8f), year, dark)
        return
    }
    val look = passportLook(year, dark)
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.fillMaxWidth().height(320.dp).clip(shape).background(look.page).border(1.dp, look.pageEdge, shape)
            .semantics { contentDescription = "Working out this page" },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), color = look.label, strokeWidth = 2.dp)
    }
}
