package com.mangalivetranslator.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.R
import com.mangalivetranslator.app.ui.theme.AppSpace
import com.mangalivetranslator.app.ui.theme.CoralAccent
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqSurfaceCard
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import com.mangalivetranslator.app.ui.theme.SurfaceCard
import com.mangalivetranslator.app.ui.theme.TextPrimary

/**
 * Pílula discreta no cabeçalho para alternar entre os dois "apps dentro do app":
 * - No universo Manga Live (laranja), mostra a logo verde do HQ Reader ("HQs")
 * - No universo HQ Reader (verde escuro), mostra a logo laranja do Manga Live ("Mangás")
 */
@Composable
fun AppSpaceSwitcherPill(
    currentSpace: AppSpace,
    onSwitchSpace: (AppSpace) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetSpace = if (currentSpace == AppSpace.MANGA) AppSpace.HQ else AppSpace.MANGA
    val iconRes = if (targetSpace == AppSpace.HQ) {
        R.drawable.ic_hq_reader_mark
    } else {
        R.drawable.ic_manga_live_mark
    }
    val label = if (targetSpace == AppSpace.HQ) "HQs" else "Mangás"
    val borderColor = if (targetSpace == AppSpace.HQ) HqGreenAccent else CoralAccent
    val bgColor = if (targetSpace == AppSpace.HQ) HqSurfaceCard else SurfaceCard
    val textColor = if (targetSpace == AppSpace.HQ) HqTextPrimary else TextPrimary

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor.copy(alpha = 0.75f), RoundedCornerShape(999.dp))
            .clickable { onSwitchSpace(targetSpace) }
            .padding(start = 5.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
