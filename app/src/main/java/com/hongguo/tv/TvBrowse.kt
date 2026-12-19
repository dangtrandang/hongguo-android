package com.hongguo.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hongguo.account.protocol.RankBoard
import com.hongguo.android.*

@Composable
internal fun TvBrowse(state: HongguoUiState, model: HongguoViewModel, entryFocus: FocusRequester, focusRail: (() -> Unit)? = null) {
    when (state.tab) {
        AppTab.HOME -> TvHome(state, model, entryFocus, focusRail)
        AppTab.CATEGORY -> Discover(state, model, entryFocus)
        AppTab.RANK -> Ranking(state, model, entryFocus)
        AppTab.SEARCH -> Search(state, model, entryFocus)
        else -> Unit
    }
}

@Composable
private fun Title(text: String) = Text(text, color = Color.White, fontSize = 24.sp,
    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Discover(state: HongguoUiState, model: HongguoViewModel, entry: FocusRequester) {
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val filterFocus = remember { FocusRequester() }
    var restoreFilter by rememberSaveable { mutableStateOf(false) }
    fun closeFilters(apply: Boolean) {
        if (apply) model.applyBrowse() else model.discardBrowseDraft()
        filtersOpen = false
        restoreFilter = true
    }
    BackHandler(enabled = filtersOpen) { closeFilters(false) }
    if (filtersOpen) {
        Column(Modifier.fillMaxSize().testTag("tv_filters"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Title("Lọc")
                Spacer(Modifier.weight(1f))
                TvButton("Xem kết quả", { closeFilters(true) }, Modifier.focusRequester(entry), selected = true)
                TvButton("Đặt lại", { model.resetBrowse(); filtersOpen = false; restoreFilter = true })
                TvButton("Hủy", { closeFilters(false) })
            }
            if (state.filtersLoading) Text("Đang tải bộ lọc…", color = Color.LightGray)
            state.filtersError?.let { issue ->
                Text(issue, color = Color.LightGray)
                TvButton("Thử lại", model::reloadFilters)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(4.dp)) {
                items(state.filterGroups, key = { it.key }) { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(group.label, color = Color.White, fontSize = 15.sp)
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            group.options.forEach { option ->
                                TvButton(option.label, { model.selectFilter(group.key, option.id) },
                                    selected = state.browseDraft.options[group.key].orEmpty() == option.id)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { entry.requestFocus() }
        return
    }
    Column(Modifier.fillMaxSize().testTag("tv_discover"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Title("Khám phá")
            Spacer(Modifier.weight(1f))
            TvButton("BXH", model::openRank, Modifier.testTag("tv_open_rank"))
            TvButton("Lọc", { filtersOpen = true }, Modifier.focusRequester(filterFocus).testTag("tv_open_filters"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("short_play" to "Phim ngắn", "comic_series" to "Hoạt hình", "ai_series" to "Phim AI").forEach { (genre, label) ->
                val selected = genre == state.browseDraft.genre
                TvButton(label, { model.changeGenre(genre) }, if (selected) Modifier.focusRequester(entry) else Modifier,
                    selected = selected)
            }
        }
        key(state.browseApplied) {
            val feed = state.category
            CatalogGrid(feed.items, model::openDrama, feed.loading || feed.loadingMore, feed.error,
                if (feed.items.isEmpty()) model::applyBrowse else model::loadMoreBrowse,
                feed.hasMore, model::loadMoreBrowse, "Danh mục hiện chưa có phim")
        }
    }
    LaunchedEffect(filtersOpen) { if (restoreFilter) { filterFocus.requestFocus(); restoreFilter = false } }
}

@Composable
private fun Ranking(state: HongguoUiState, model: HongguoViewModel, entry: FocusRequester) {
    Column(Modifier.fillMaxSize().testTag("tv_rank"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title("BXH")
            Spacer(Modifier.weight(1f))
            TvButton("Quay lại", model::closeRank)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RankBoard.entries.forEach { board ->
                val selected = board == state.rankBoard
                TvButton(board.label, { model.selectRankBoard(board) },
                    if (selected) Modifier.focusRequester(entry) else Modifier, selected = selected)
            }
        }
        key(state.rankBoard) {
            val cards = remember(state.rankEntries) { state.rankEntries.map { it.toCard() } }
            val ranks = remember(state.rankEntries) { state.rankEntries.associate { it.series.id to it.rank } }
            CatalogGrid(cards, model::openDrama, state.rankLoading, state.rankError, model::retryRank,
                state.rankPage < state.rankTotalPages, model::loadMoreRank, "Chưa có dữ liệu BXH", ranks)
        }
    }
}

@Composable
private fun Search(state: HongguoUiState, model: HongguoViewModel, entry: FocusRequester) {
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); model.search() }
    val resultFocus = remember { FocusRequester() }
    var moveToResults by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("tv_search"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title("Tìm kiếm")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = state.query, onValueChange = model::updateQuery,
                placeholder = { Text("Nhập tên phim hoặc từ khóa") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { moveToResults = true; submit() }),
                modifier = Modifier.weight(1f).focusRequester(entry).testTag("tv_search_query"))
            TvButton("Tìm", { moveToResults = true; submit() }, enabled = state.query.isNotBlank())
            if (state.searching) TvButton("Hủy", model::cancelSearch)
        }
        if (state.suggestions.isNotEmpty() && !state.searching) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                state.suggestions.forEach { value ->
                    TvButton(value, { keyboard?.hide(); moveToResults = true; model.pickSuggestion(value) })
                }
            }
        }
        if (state.searchedQuery.isNotBlank() || state.searching || state.searchError != null) {
            key(state.searchedQuery) {
                CatalogGrid(state.results, model::openDrama, state.searching || state.loadingMore, state.searchError,
                    if (state.results.isEmpty()) model::search else model::loadMore,
                    state.hasMore, model::loadMore, "Không tìm thấy phim liên quan", firstFocus = resultFocus)
            }
        } else if (state.home.items.isNotEmpty()) {
            Text("Có thể bạn thích", color = Color.LightGray, fontSize = 16.sp)
            CatalogGrid(state.home.items.take(10), model::openDrama, false, null, {}, false, {}, "")
        }
    }
    LaunchedEffect(state.searching, state.results) {
        if (moveToResults && !state.searching) {
            if (state.results.isNotEmpty()) resultFocus.requestFocus()
            moveToResults = false
        }
    }
}

@Composable
private fun CatalogGrid(cards: List<DramaCard>, open: (DramaCard) -> Unit, loading: Boolean,
                        error: String?, retry: () -> Unit, hasMore: Boolean, more: () -> Unit,
                        empty: String, ranks: Map<String, Int> = emptyMap(), firstFocus: FocusRequester? = null) {
    var returnId by rememberSaveable { mutableStateOf("") }
    val restore = remember { FocusRequester() }
    val layout = rememberLazyGridState()
    LazyVerticalGrid(GridCells.Adaptive(minSize = 106.dp), state = layout, modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
        contentPadding = PaddingValues(4.dp)) {
        itemsIndexed(cards, key = { _, card -> card.id }) { index, card ->
            val isReturn = card.id == returnId
            val extra = when {
                isReturn && index == 0 && firstFocus != null -> Modifier.focusRequester(firstFocus).focusRequester(restore)
                isReturn -> Modifier.focusRequester(restore)
                index == 0 && firstFocus != null -> Modifier.focusRequester(firstFocus)
                else -> Modifier
            }
            PosterTile(card, ranks[card.id], extra) { returnId = card.id; open(card) }
            if (isReturn) LaunchedEffect(Unit) {
                restore.requestFocus()
                returnId = ""
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    loading -> Text("Đang tải…", color = Color.LightGray)
                    error != null -> { Text(error, color = Color.LightGray); TvButton("Thử lại", retry) }
                    cards.isEmpty() -> Text(empty, color = Color.LightGray)
                    hasMore -> TvButton("Tải thêm", more)
                }
            }
        }
    }
}

@Composable
private fun PosterTile(card: DramaCard, rank: Int?, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    Column(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
        .clip(shape).clickable(role = Role.Button, onClick = onClick)
        .padding(3.dp).testTag("tv_card_${card.id}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(.85f).clip(shape).background(Color(0xFF292629))) {
            AsyncImage(model = card.cover, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (rank != null && rank > 0) Text("#$rank", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0xDA432A29)).padding(horizontal = 5.dp))
        }
        Text(card.title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 19.sp,
            maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        if (card.episodeCount > 0) Text("Trọn bộ ${card.episodeCount} tập", color = Color.LightGray, fontSize = 13.sp)
    }
}
