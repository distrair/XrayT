package app.xrayt

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.*
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun formatUpdatedAgo(updatedAt: Long, now: Long = System.currentTimeMillis()): String {
    if (updatedAt <= 0L) return ""
    val diffMs = (now - updatedAt).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        minutes < 1 -> "Updated just now"
        minutes < 60 -> "Updated ${minutes}m ago"
        hours < 24 -> "Updated ${hours}h ago"
        else -> "Updated ${days}d ago"
    }
}

internal class ProfileActions(
    val open: () -> Unit,
    val export: (String, String) -> Unit,
    val copy: (String, String) -> Unit
)

private fun sanitizeJsonFilename(name: String): String {
    val clean = name.trim().replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_')
    return "${clean.ifBlank { "profile" }}.json"
}

private data class PendingProfileDelete(val subId: String, val subName: String, val index: Int, val name: String)
private data class ProfileDetailsTarget(val name: String, val subName: String, val rawConfig: String)
private data class ShareSubTarget(val name: String, val url: String)
private data class ShareProfileTarget(val name: String, val rawConfig: String, val uri: String?)

@Composable
private fun QrCodeBox(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { runCatching { QrCode.encode(text) }.getOrNull() }
    if (matrix != null) {
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.medium,
            color = Color.White
        ) {
            Canvas(modifier = Modifier.padding(14.dp).size(200.dp)) {
                val cellSize = size.width / matrix.size
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix[x, y]) {
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(x * cellSize, y * cellSize),
                                size = Size(cellSize + 0.5f, cellSize + 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

internal class ProfileHeaderScroll : NestedScrollConnection {
    var height = 0
    var offset by mutableFloatStateOf(0f)
        private set

    // Move the header first. The list gets only the distance left after reaching an edge.
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val before = offset.coerceAtLeast(-height.toFloat())
        offset = (before + available.y).coerceIn(-height.toFloat(), 0f)
        return Offset(0f, offset - before)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
internal fun ProfilesPane(
    subs: List<Subscription>,
    save: (List<Subscription>, Pair<String?, Int>) -> Unit,
    selection: Pair<String?, Int>,
    select: (String?, Int) -> Unit,
    collapseHeader: Boolean,
    vpnRunning: Boolean,
    allowBulkPaste: Boolean = false,
    notify: (String) -> Unit
) {
    var edit by remember { mutableStateOf<Subscription?>(null) }
    var pendingDelete by remember { mutableStateOf<Subscription?>(null) }
    var pendingProfileDelete by remember { mutableStateOf<PendingProfileDelete?>(null) }
    var profileDetails by remember { mutableStateOf<ProfileDetailsTarget?>(null) }
    var shareSubTarget by remember { mutableStateOf<ShareSubTarget?>(null) }
    var shareProfileTarget by remember { mutableStateOf<ShareProfileTarget?>(null) }
    var importUriDialog by rememberSaveable { mutableStateOf(false) }
    var importUriText by rememberSaveable { mutableStateOf("") }
    var addMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val (activeSub, activeIdx) = selection
    var busy by remember { mutableStateOf<String?>(null) }
    var pingingSub by remember { mutableStateOf<String?>(null) }
    var pingResults by remember { mutableStateOf<Map<String, List<State<ProfilePing?>>>>(emptyMap()) }
    val scope = rememberCoroutineScope()
    val latestSubs by rememberUpdatedState(subs)
    val latestSelection by rememberUpdatedState(selection)
    val latestSave by rememberUpdatedState(save)
    fun saveAndReconcile(
        newSubs: List<Subscription>,
        explicitSelection: Pair<String?, Int>? = null
    ) {
        val (id, index) = latestSelection
        latestSave(newSubs, explicitSelection ?: reconcileActiveSelection(latestSubs, newSubs, id, index))
    }
    fun importProfiles(body: String, fromPaste: Boolean) {
        scope.launch {
            try {
                val singleUri = fromPaste && !allowBulkPaste
                val configs = withContext(Dispatchers.IO) {
                    if (singleUri) {
                        check(body.contains("://") && !body.contains(Regex("\\s"))) {
                            "Enter one Xray-compatible URI"
                        }
                    }
                    val parsed = if (fromPaste && allowBulkPaste) Fetcher.parsePastedUris(body) else Fetcher.parse(body)
                    if (singleUri) check(parsed.size == 1) { "URI must contain exactly one supported profile" }
                    check(parsed.any { profileKind(it) != ProfileKind.UNSUPPORTED }) { "No supported profiles found" }
                    parsed
                }
                saveAndReconcile(addLocalProfiles(latestSubs, configs))
                if (fromPaste) importUriDialog = false
                notify(if (singleUri) "URI imported" else "Imported ${configs.size} item(s)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "Could not import profiles")
            }
        }
    }
    val actions = rememberProfileActions(notify) { body -> importProfiles(body, fromPaste = false) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      Box(Modifier.widthIn(max = 840.dp).fillMaxHeight().fillMaxWidth()) {
        Column(Modifier.fillMaxSize()) {
            val title: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Your profiles", style = MaterialTheme.typography.headlineSmall)
                }
            }
            if (subs.isEmpty()) {
                title()
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No subscriptions or profiles yet. Tap + to add one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val initialPage = remember {
                    subs.indexOfFirst { it.id == activeSub }.coerceAtLeast(0)
                }
                val pagerState = rememberPagerState(
                    initialPage = initialPage,
                    pageCount = { subs.size }
                )
                LaunchedEffect(subs.size) {
                    if (subs.isNotEmpty() && pagerState.currentPage >= subs.size) {
                        pagerState.scrollToPage(subs.lastIndex)
                    }
                }
                val selectedTab = pagerState.currentPage.coerceIn(0, subs.lastIndex)
                val tabTitle: (Subscription) -> String = { s ->
                    s.name.ifBlank { s.url.ifBlank { "Imported profiles" } }
                }
                val tabIndicator: @Composable TabIndicatorScope.() -> Unit = {
                    TabRowDefaults.PrimaryIndicator(
                        width = Dp.Unspecified,
                        modifier = Modifier.tabIndicatorLayout { measurable, constraints, tabPositions ->
                            if (tabPositions.isEmpty()) {
                                return@tabIndicatorLayout layout(0, 0) {}
                            }
                            val current = pagerState.currentPage.coerceIn(0, tabPositions.lastIndex)
                            val offset = pagerState.currentPageOffsetFraction
                            val target = when {
                                offset > 0f -> (current + 1).coerceAtMost(tabPositions.lastIndex)
                                offset < 0f -> (current - 1).coerceAtLeast(0)
                                else -> current
                            }
                            val fraction = abs(offset).coerceIn(0f, 1f)
                            val currentPos = tabPositions[current]
                            val targetPos = tabPositions[target]
                            val left = lerp(currentPos.left, targetPos.left, fraction)
                            val indicatorWidth = lerp(currentPos.contentWidth, targetPos.contentWidth, fraction)
                                .coerceAtLeast(24.dp)
                            val widthPx = indicatorWidth.roundToPx()
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = widthPx, maxWidth = widthPx)
                            )
                            layout(placeable.width, placeable.height) {
                                placeable.placeRelative(
                                    x = left.roundToPx(),
                                    y = 0
                                )
                            }
                        }
                    )
                }
                val haptics = LocalHapticFeedback.current
                var draggingSubId by remember { mutableStateOf<String?>(null) }
                var dragOffsetX by remember { mutableFloatStateOf(0f) }
                val tabBounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
                val tabsContent: @Composable () -> Unit = {
                    subs.forEachIndexed { index, s ->
                        key(s.id) {
                            val isDragging = draggingSubId == s.id
                            Tab(
                                selected = selectedTab == index,
                                onClick = {
                                    if (draggingSubId == null) {
                                        scope.launch { pagerState.animateScrollToPage(index) }
                                    }
                                },
                                modifier = Modifier
                                    .zIndex(if (isDragging) 1f else 0f)
                                    .onGloballyPositioned { coords ->
                                        tabBounds[s.id] = coords.positionInParent().x to coords.size.width.toFloat()
                                    }
                                    .graphicsLayer {
                                        if (isDragging) {
                                            translationX = dragOffsetX
                                            scaleX = 1.05f
                                            scaleY = 1.05f
                                            alpha = 0.9f
                                        }
                                    }
                                    .pointerInput(s.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                if (latestSubs.size > 1) {
                                                    draggingSubId = s.id
                                                    dragOffsetX = 0f
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            },
                                            onDragEnd = {
                                                draggingSubId = null
                                                dragOffsetX = 0f
                                            },
                                            onDragCancel = {
                                                draggingSubId = null
                                                dragOffsetX = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                if (draggingSubId != s.id) return@detectDragGesturesAfterLongPress
                                                change.consume()
                                                dragOffsetX += dragAmount.x
                                                val currentList = latestSubs
                                                val curIdx = currentList.indexOfFirst { it.id == s.id }
                                                if (curIdx < 0) return@detectDragGesturesAfterLongPress
                                                val (curLeft, curWidth) = tabBounds[s.id] ?: return@detectDragGesturesAfterLongPress
                                                val draggedCenter = curLeft + curWidth / 2f + dragOffsetX
                                                val targetIdx = when {
                                                    dragOffsetX > 0f && curIdx < currentList.lastIndex -> {
                                                        val nextId = currentList[curIdx + 1].id
                                                        val (nextLeft, nextWidth) = tabBounds[nextId] ?: return@detectDragGesturesAfterLongPress
                                                        if (draggedCenter > nextLeft + nextWidth / 2f) curIdx + 1 else curIdx
                                                    }
                                                    dragOffsetX < 0f && curIdx > 0 -> {
                                                        val prevId = currentList[curIdx - 1].id
                                                        val (prevLeft, prevWidth) = tabBounds[prevId] ?: return@detectDragGesturesAfterLongPress
                                                        if (draggedCenter < prevLeft + prevWidth / 2f) curIdx - 1 else curIdx
                                                    }
                                                    else -> curIdx
                                                }
                                                if (targetIdx != curIdx) {
                                                    val targetId = currentList[targetIdx].id
                                                    val (targetLeft, targetWidth) = tabBounds[targetId] ?: return@detectDragGesturesAfterLongPress
                                                    val viewedId = currentList.getOrNull(pagerState.currentPage)?.id
                                                    val reordered = moveSubscription(currentList, curIdx, targetIdx)
                                                    dragOffsetX -= (targetLeft + targetWidth / 2f) - (curLeft + curWidth / 2f)
                                                    saveAndReconcile(reordered)
                                                    if (viewedId != null) {
                                                        val newPage = reordered.indexOfFirst { it.id == viewedId }
                                                        if (newPage >= 0 && newPage != pagerState.currentPage) {
                                                            scope.launch { pagerState.scrollToPage(newPage) }
                                                        }
                                                    }
                                                }
                                            }
                                        )
                                    },
                                text = {
                                    Text(
                                        tabTitle(s),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
                val header = if (collapseHeader) remember(subs[selectedTab]) { ProfileHeaderScroll() } else null
                val scrollModifier = if (header != null) Modifier.nestedScroll(header) else Modifier
                val headerModifier = if (header == null) Modifier else Modifier.clipToBounds().layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    header.height = placeable.height
                    val y = header.offset.roundToInt().coerceAtLeast(-placeable.height)
                    layout(placeable.width, placeable.height + y) {
                        if (y > -placeable.height) placeable.placeRelative(0, y)
                    }
                }
                Column(headerModifier) {
                    title()
                    if (subs.size <= 3) {
                        PrimaryTabRow(
                            selectedTabIndex = selectedTab,
                            indicator = tabIndicator,
                            tabs = tabsContent
                        )
                    } else {
                        PrimaryScrollableTabRow(
                            selectedTabIndex = selectedTab,
                            edgePadding = 16.dp,
                            indicator = tabIndicator,
                            tabs = tabsContent
                        )
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    key = { subs[it].id }
                ) { page ->
                    val s = subs.getOrNull(page) ?: return@HorizontalPager
                    var menuExpanded by remember { mutableStateOf(false) }
                    val visibleConfigs = remember(s.configs) {
                        s.configs.mapIndexedNotNull { index, config ->
                            profileKind(config).takeUnless { it == ProfileKind.UNSUPPORTED }?.let { index to it }
                        }
                    }
                    val profiles = remember(visibleConfigs) { visibleConfigs.filter { it.second == ProfileKind.PROXY } }
                    val profileCount = profiles.size
                    val countLabel = if (profileCount == 1) "1 profile" else "$profileCount profiles"
                    val updatedLabel = if (s.url.isNotBlank()) formatUpdatedAgo(s.updatedAt) else ""
                    val summaryText = if (updatedLabel.isNotEmpty()) "$countLabel · $updatedLabel" else countLabel

                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = summaryText,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            OutlinedButton(
                                onClick = {
                                    if (vpnRunning) {
                                        notify("Disconnect to ping profiles")
                                        return@OutlinedButton
                                    }
                                    scope.launch {
                                        pingingSub = s.id
                                        try {
                                            val results = List(s.configs.size) { mutableStateOf<ProfilePing?>(null) }
                                            pingResults = pingResults + (s.id to results)
                                            XrayPinger.ping(profiles.map { s.configs[it.first] }) { index, result ->
                                                results[profiles[index].first].value = result
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            notify(e.message ?: "Ping failed")
                                        } finally {
                                            pingingSub = null
                                        }
                                    }
                                },
                                enabled = busy == null && pingingSub == null && profileCount > 0,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                if (pingingSub == s.id) {
                                    LoadingIndicator(modifier = Modifier.size(16.dp))
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.MonitorHeart,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Ping all", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            if (s.url.isNotBlank()) {
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = s.id
                                            try {
                                                val c = withContext(Dispatchers.IO) { Fetcher.fetch(s) }
                                                val now = System.currentTimeMillis()
                                                if (s !in latestSubs) return@launch
                                                saveAndReconcile(latestSubs.map { if (it.id == s.id) it.copy(configs = c, updatedAt = now) else it })
                                                if (c == s.configs) {
                                                    notify("Up to date")
                                                } else {
                                                    pingResults = pingResults - s.id
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                notify(e.message ?: "Update failed")
                                            } finally {
                                                busy = null
                                            }
                                        }
                                    },
                                    enabled = busy == null && pingingSub == null,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    if (busy == s.id) {
                                        LoadingIndicator(modifier = Modifier.size(16.dp))
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Update", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "Subscription actions")
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    if (!isLocalProfilesSub(s)) {
                                        DropdownMenuItem(
                                            text = { Text("Edit") },
                                            onClick = { menuExpanded = false; edit = s }
                                        )
                                        if (s.url.isNotBlank()) {
                                            DropdownMenuItem(
                                                text = { Text("Share") },
                                                onClick = {
                                                    menuExpanded = false
                                                    shareSubTarget = ShareSubTarget(
                                                        name = tabTitle(s),
                                                        url = s.url
                                                    )
                                                }
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Delete") },
                                        onClick = { menuExpanded = false; pendingDelete = s }
                                    )
                                }
                            }
                        }

                        if (visibleConfigs.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    when {
                                        s.configs.isNotEmpty() -> "No Xray proxy profiles found in the saved data."
                                        s.url.isBlank() -> "No profiles yet."
                                        else -> "No profiles yet. Update this subscription to fetch them."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = scrollModifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                            ) {
                                itemsIndexed(visibleConfigs, key = { _, item -> item.first }) { visibleIdx, (i, kind) ->
                                    val c = s.configs[i]
                                    if (kind == ProfileKind.NOTICE) {
                                        Text(
                                            profileTitle(c),
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        return@itemsIndexed
                                    }
                                    val isActive = activeSub == s.id && activeIdx == i
                                    val protocolLabel = profileProtocolLabel(c)
                                    // Only adjacent profiles share corners. Notices start a new group.
                                    val hasPrevious = visibleConfigs.getOrNull(visibleIdx - 1)?.second == ProfileKind.PROXY
                                    val hasNext = visibleConfigs.getOrNull(visibleIdx + 1)?.second == ProfileKind.PROXY
                                    val shapeIndex = if (hasPrevious) 1 else 0
                                    SegmentedListItem(
                                        onClick = { select(s.id, i) },
                                        modifier = Modifier.semantics {
                                            role = Role.Button
                                            selected = isActive
                                        },
                                        colors = ListItemDefaults.segmentedColors(
                                            containerColor = if (isActive) MaterialTheme.colorScheme.secondaryContainer
                                                else MaterialTheme.colorScheme.surfaceContainer
                                        ),
                                        shapes = ListItemDefaults.segmentedShapes(
                                            index = shapeIndex,
                                            count = shapeIndex + if (hasNext) 2 else 1
                                        ),
                                        leadingContent = {
                                            Box(Modifier.size(24.dp)) {
                                                if (isActive) Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                        },
                                        supportingContent = protocolLabel?.let { label ->
                                            {
                                                Text(
                                                    label,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        },
                                        trailingContent = {
                                            val ping = pingResults[s.id]?.getOrNull(i)?.value
                                            var profileMenuExpanded by remember { mutableStateOf(false) }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                if (ping != null) {
                                                    val label = ping.delayMs?.let { "$it ms" }
                                                        ?: ping.error
                                                        ?: if (ping.timedOut) "Timeout" else "Failed"
                                                    Text(
                                                        label,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (ping.delayMs != null) MaterialTheme.colorScheme.primary
                                                            else MaterialTheme.colorScheme.error
                                                    )
                                                }
                                                Box {
                                                    IconButton(
                                                        onClick = { profileMenuExpanded = true },
                                                        modifier = Modifier.size(48.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Filled.MoreVert,
                                                            contentDescription = "Profile actions",
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                    DropdownMenu(
                                                        expanded = profileMenuExpanded,
                                                        onDismissRequest = { profileMenuExpanded = false }
                                                    ) {
                                                        DropdownMenuItem(
                                                            text = { Text("Details") },
                                                            leadingIcon = {
                                                                Icon(
                                                                    imageVector = Icons.Filled.Info,
                                                                    contentDescription = null
                                                                )
                                                            },
                                                            onClick = {
                                                                profileMenuExpanded = false
                                                                profileDetails = ProfileDetailsTarget(
                                                                    name = configName(c),
                                                                    subName = tabTitle(s),
                                                                    rawConfig = c
                                                                )
                                                            }
                                                        )
                                                        DropdownMenuItem(
                                                            text = { Text("Share") },
                                                            leadingIcon = {
                                                                Icon(
                                                                    imageVector = Icons.Filled.Share,
                                                                    contentDescription = null
                                                                )
                                                            },
                                                            onClick = {
                                                                profileMenuExpanded = false
                                                                scope.launch {
                                                                    val uri = withContext(Dispatchers.IO) {
                                                                        Fetcher.convertXrayJsonToShareLink(c)
                                                                    }
                                                                    shareProfileTarget = ShareProfileTarget(
                                                                        name = configName(c),
                                                                        rawConfig = c,
                                                                        uri = uri
                                                                    )
                                                                }
                                                            }
                                                        )
                                                        DropdownMenuItem(
                                                            text = { Text("Remove") },
                                                            leadingIcon = {
                                                                Icon(
                                                                    imageVector = Icons.Filled.DeleteOutline,
                                                                    contentDescription = null
                                                                )
                                                            },
                                                            onClick = {
                                                                profileMenuExpanded = false
                                                                pendingProfileDelete = PendingProfileDelete(
                                                                    subId = s.id,
                                                                    subName = tabTitle(s),
                                                                    index = i,
                                                                    name = configName(c)
                                                                )
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        content = {
                                            Text(
                                                configName(c),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        ProfileMenuBackHandler(addMenuExpanded) { addMenuExpanded = false }
        FloatingActionButtonMenu(
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            expanded = addMenuExpanded,
            button = {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                        if (addMenuExpanded) TooltipAnchorPosition.Start else TooltipAnchorPosition.Above
                    ),
                    tooltip = {
                        PlainTooltip {
                            Text(if (addMenuExpanded) "Close profile actions" else "Add or import profiles")
                        }
                    },
                    state = rememberTooltipState()
                ) {
                    ToggleFloatingActionButton(
                        modifier = Modifier.semantics {
                            contentDescription = "Profile actions"
                            stateDescription = if (addMenuExpanded) "Expanded" else "Collapsed"
                        },
                        checked = addMenuExpanded,
                        onCheckedChange = { addMenuExpanded = it }
                    ) {
                        val imageVector by remember {
                            derivedStateOf {
                                if (checkedProgress > 0.5f) Icons.Filled.Close else Icons.Filled.Add
                            }
                        }
                        Icon(
                            painter = rememberVectorPainter(imageVector),
                            contentDescription = null,
                            modifier = Modifier.animateIcon(checkedProgress = { checkedProgress })
                        )
                    }
                }
            }
        ) {
            FloatingActionButtonMenuItem(
                onClick = { addMenuExpanded = false; edit = Subscription() },
                icon = { Icon(Icons.Filled.Subscriptions, contentDescription = null) },
                text = { Text("Add subscription") }
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    addMenuExpanded = false
                    importUriText = ""
                    importUriDialog = true
                },
                icon = { Icon(Icons.Filled.Link, contentDescription = null) },
                text = { Text("Import Xray URI") }
            )
            FloatingActionButtonMenuItem(
                onClick = { addMenuExpanded = false; actions.open() },
                icon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
                text = { Text("Import JSON file") }
            )
        }
      }
    }
    edit?.let { cur ->
        SubDialog(cur, onDismiss = { edit = null }) { n ->
            saveAndReconcile(if (subs.any { it.id == n.id }) subs.map { if (it.id == n.id) n else it } else subs + n)
            edit = null
        }
    }
    if (importUriDialog) {
        val invalidPaste = remember(importUriText, allowBulkPaste) {
            allowBulkPaste && importUriText.isNotBlank() && !Fetcher.isUriPaste(importUriText)
        }
        AlertDialog(
            onDismissRequest = { importUriDialog = false },
            title = { Text("Import Xray URI") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importUriText,
                        onValueChange = { importUriText = it },
                        label = { Text("URI") },
                        isError = invalidPaste,
                        placeholder = { Text("vless://…") },
                        supportingText = {
                            Text(when {
                                invalidPaste -> "Only URIs are accepted. For JSON, choose Import JSON file."
                                allowBulkPaste -> "Paste one Xray-compatible URI per line"
                                else -> "Enter one Xray-compatible URI"
                            })
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = !allowBulkPaste,
                        maxLines = if (allowBulkPaste) 5 else 1
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = importUriText.isNotBlank() && !invalidPaste,
                    onClick = {
                        importProfiles(importUriText.trim(), fromPaste = true)
                    }
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { importUriDialog = false }) { Text("Cancel") }
            }
        )
    }
    pendingDelete?.let { sub ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete subscription?") },
            text = { Text("${sub.name.ifBlank { sub.url.ifBlank { "Imported profiles" } }} and its profiles will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    pingResults = pingResults - sub.id
                    saveAndReconcile(subs.filter { it.id != sub.id })
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
    profileDetails?.let { target ->
        val prettyJson = remember(target.rawConfig) { formatProfileJson(target.rawConfig) }
        val protocol = remember(target.rawConfig) { profileProtocolLabel(target.rawConfig) }
        val endpoint = remember(target.rawConfig) { profileEndpointLabel(target.rawConfig) }
        AlertDialog(
            onDismissRequest = { profileDetails = null },
            title = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Subscription: ${target.subName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (protocol != null) {
                        Text(
                            "Protocol: $protocol",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (endpoint != null) {
                        Text(
                            "Server: $endpoint",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                    ) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                            SelectionContainer {
                                Text(
                                    prettyJson,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { profileDetails = null }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = {
                    actions.copy("Profile JSON", prettyJson)
                }) { Text("Copy JSON") }
            }
        )
    }
    shareSubTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { shareSubTarget = null },
            title = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QrCodeBox(target.url)
                    Text(
                        target.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { shareSubTarget = null }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = {
                    actions.copy("Subscription URL", target.url)
                }) { Text("Copy URL") }
            }
        )
    }
    shareProfileTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { shareProfileTarget = null },
            title = { Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (target.uri != null) {
                        QrCodeBox(target.uri)
                    } else {
                        Text(
                            "This profile cannot be converted to a share URI. You can export it as a JSON file instead.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        if (target.uri != null) {
                            FilledTonalButton(onClick = {
                                actions.copy("Profile URI", target.uri)
                            }) {
                                Text("Copy URI")
                            }
                        }
                        OutlinedButton(onClick = {
                            actions.export(sanitizeJsonFilename(target.name), formatProfileJson(target.rawConfig))
                        }) {
                            Text("Export JSON")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { shareProfileTarget = null }) { Text("Close") }
            }
        )
    }
    pendingProfileDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingProfileDelete = null },
            title = { Text("Remove profile?") },
            text = { Text("${target.name} will be removed from ${target.subName}.") },
            confirmButton = {
                TextButton(onClick = {
                    val explicitSelection = if (activeSub == target.subId) {
                        when {
                            activeIdx == target.index -> null to 0
                            activeIdx > target.index -> target.subId to (activeIdx - 1)
                            else -> activeSub to activeIdx
                        }
                    } else {
                        activeSub to activeIdx
                    }
                    pingResults[target.subId]?.let { list ->
                        if (target.index in list.indices) {
                            val updated = list.filterIndexed { idx, _ -> idx != target.index }
                            pingResults = if (updated.isEmpty()) pingResults - target.subId else pingResults + (target.subId to updated)
                        }
                    }
                    saveAndReconcile(removeProfile(subs, target.subId, target.index), explicitSelection)
                    pendingProfileDelete = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingProfileDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun F(label: String, v: String, lines: Int = 1, on: (String) -> Unit) =
    OutlinedTextField(v, on, label = { Text(label) }, minLines = lines, modifier = Modifier.fillMaxWidth())

@Composable
fun SubDialog(s: Subscription, onDismiss: () -> Unit, onSave: (Subscription) -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    var url by remember { mutableStateOf(s.url) }
    var hwid by remember { mutableStateOf(s.hwid) }
    var ua by remember { mutableStateOf(s.userAgent) }
    var hdr by remember { mutableStateOf(s.extraHeaders) }
    var advancedExpanded by remember { mutableStateOf(hwid.isNotBlank() || ua.isNotBlank() || hdr.isNotBlank()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Subscription") },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() || url.isNotBlank(),
                onClick = {
                    onSave(s.copy(name = name.trim(), url = url.trim(), hwid = hwid.trim(), userAgent = ua.trim(),
                        extraHeaders = hdr))
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                F("Name", name) { name = it }
                F("URL", url) { url = it }
                TextButton(
                    onClick = { advancedExpanded = !advancedExpanded },
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text(if (advancedExpanded) "Hide advanced settings" else "Advanced settings")
                }
                if (advancedExpanded) {
                    F("x-hwid", hwid) { hwid = it }
                    OutlinedTextField(
                        value = ua,
                        onValueChange = { ua = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("User-Agent") },
                        placeholder = { Text(Fetcher.defaultUserAgent) },
                        singleLine = true
                    )
                    F("Extra request headers (Name: value per line)", hdr, 3) { hdr = it }
                }
            }
        }
    )
}
