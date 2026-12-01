package com.teaching.magnetplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teaching.magnetplayer.search.MagnetSearchResult
import com.teaching.magnetplayer.ui.MainViewModel
import com.teaching.magnetplayer.util.Format

@Composable
fun SearchScreen(vm: MainViewModel) {
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val info by vm.searchInfo.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    var showIndexer by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var urlInput by androidx.compose.runtime.remember(settings.torznabUrl) { androidx.compose.runtime.mutableStateOf(settings.torznabUrl) }
    var keyInput by androidx.compose.runtime.remember(settings.torznabKey) { androidx.compose.runtime.mutableStateOf(settings.torznabKey) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = vm::setSearchQuery,
                modifier = Modifier.weight(1f),
                placeholder = { Text("搜索片名 / 番号 / 关键词") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.runSearch() }),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                enabled = !searching && query.isNotBlank(),
                onClick = { vm.runSearch() },
                shape = RoundedCornerShape(14.dp),
            ) { Text("搜索") }
            IconButton(onClick = { showIndexer = true }) {
                Icon(Icons.Rounded.Settings, contentDescription = "索引器设置")
            }
        }

        if (showIndexer) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showIndexer = false },
                title = { Text("自定义索引器（可选）") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "支持 Jackett / Prowlarr 的 Torznab 接口。填入聚合地址与 API Key 后，即可一次搜索几十个索引源。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            label = { Text("Torznab 地址") },
                            placeholder = { Text("http://192.168.1.10:9117/api/v2.0/indexers/all/results/torznab") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            label = { Text("API Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        vm.saveTorznab(urlInput, keyInput)
                        showIndexer = false
                    }) { Text("保存") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showIndexer = false }) { Text("取消") }
                },
            )
        }

        if (searching) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
        }
        info?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.padding(top = 6.dp))
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (results.isEmpty() && !searching) {
                item {
                    Text(
                        if (query.isBlank()) "输入番号或片名开始搜索：磁力索引来自 The Pirate Bay / Nyaa / Sukebei 三个公开源。"
                        else "没有找到结果，换个关键词，或检查网络是否可达对应站点。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            items(results, key = { it.infoHash + it.provider }) { result ->
                SearchResultCard(
                    result = result,
                    onPlay = { vm.quickPlay(vm.magnetFor(result)) },
                    onOpen = { vm.previewMagnet(vm.magnetFor(result)) },
                    onCopy = { clipboard.setText(AnnotatedString(vm.magnetFor(result))) },
                )
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    result: MagnetSearchResult,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                result.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.padding(top = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${result.provider} · ${Format.size(result.sizeBytes)} · 做种 ${result.seeders}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCopy) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("复制")
                }
                TextButton(onClick = onOpen) {
                    Text("选片")
                }
                TextButton(onClick = onPlay) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("播放")
                }
            }
        }
    }
}
