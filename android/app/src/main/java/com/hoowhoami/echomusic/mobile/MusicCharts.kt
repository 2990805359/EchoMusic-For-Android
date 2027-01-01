package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.pager.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

@Composable
fun MusicCharts(nav: Navigation) {
    val result = remote("musicCharts", revision = nav.retry) { nav.library.api.call("rank_list", obj("withsong" to 1)) }
    val charts = remember(result.data) {
        result.data.rows().mapNotNull { row ->
            val entry = row.entry("rank") ?: return@mapNotNull null
            val group = row.text("rank_type_name", "type_name", "group").ifBlank {
                row.child("type_info").text("name", "title")
            }.ifBlank {
                when {
                    listOf("新歌", "热歌", "飙升", "TOP").any { it in entry.title } -> "热门"
                    listOf("欧美", "韩国", "日本", "华语", "粤语").any { it in entry.title } -> "地区"
                    else -> "特色"
                }
            }
            val update = row.text("update_frequency", "updatefrequency", "rank_id_publish_date")
            val titles = row.rows().mapNotNull {
                it.text("songname", "song_name", "audio_name", "filename", "name").clean()
                    .ifBlank { it.child("audio_info").text("audio_name") }.takeIf(String::isNotBlank)
            }.take(3)
            Triple(group, entry.copy(sub = update.ifBlank { entry.sub }), titles)
        }.distinctBy { it.second.id }
    }
    val groups = listOf("全部") + charts.map { it.first }.distinct()
    val pager = rememberPagerState { groups.size }
    val scope = rememberCoroutineScope()
    val tabs = rememberLazyListState()
    LaunchedEffect(pager.currentPage, groups) {
        tabs.animateScrollToItem(pager.currentPage.coerceAtMost(groups.lastIndex))
    }
    Refreshable(result) {
        Column {
            if (charts.isEmpty()) {
                if (nav.page == null) Reselect(nav, rememberLazyListState()) { result.refresh() }
                Status(result, "暂时没有榜单") { result.refresh() }
            }
            else {
                LazyRow(state = tabs, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(groups) { index, name ->
                        Pill(name, active = pager.currentPage == index) {
                            scope.launch { pager.animateScrollToPage(index) }
                        }
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f), verticalAlignment = Alignment.Top) { index ->
                    val current = groups[index]
                    val state = rememberLazyListState()
                    if (nav.page == null && pager.currentPage == index) Reselect(nav, state) { result.refresh() }
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 14.dp)) {
                        items(charts.filter { current == "全部" || it.first == current }, key = { it.second.id }) { (group, entry, titles) ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tile)
                                .clickable { nav.open(entry) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(entry.cover, 90, 14)
                                Column(Modifier.padding(horizontal = 14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Label(entry.title, 16, bold = true)
                                    if (titles.isEmpty()) Label(entry.sub.ifBlank { group }, 13, muted, lines = 2)
                                    titles.forEachIndexed { index, title -> Label("${index+1}   $title", 13, muted) }
                                }
                                Glyph("chevron-right", 18, muted)
                            }
                        }
                    }
                }
            }
        }
    }
}
