package com.mangalivetranslator.app.hq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import java.io.File

@Composable
fun HqCoverImage(
    comicId: String?,
    format: HqComicFormat?,
    contentDescription: String,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    modifier: Modifier = Modifier,
) {
    var coverFile by remember(comicId) {
        mutableStateOf<File?>(comicId?.let { cacheManager.findCachedCover(it) })
    }

    LaunchedEffect(comicId) {
        if (comicId == null) {
            coverFile = null
            return@LaunchedEffect
        }
        val existing = cacheManager.findCachedCover(comicId)
        if (existing != null) {
            coverFile = existing
            return@LaunchedEffect
        }
        val issue = repository.getComic(comicId) ?: return@LaunchedEffect
        coverFile = runCatching { cacheManager.getOrExtractCover(issue) }.getOrNull()
    }

    Box(
        modifier = modifier.background(HqSurfaceDark),
        contentAlignment = Alignment.Center,
    ) {
        if (coverFile != null) {
            AsyncImage(
                model = coverFile,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = HqGreenAccent,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = format?.badgeLabel ?: "HQ",
                    color = HqTextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
