package com.example.kkapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kkapp.ui.theme.KKappTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.*

// --- 1. Data Models ---

enum class ItemType(val displayName: String, val emoji: String) {
    APPLE("リンゴ", "🍎"),
    WATER("水", "💧"),
    WOOD("木材", "🪵"),
    STONE("石", "🪨"),
    BRANCH("枝", "🌿")
}

enum class PlayerDirection { FRONT, BACK }

data class PlayerView(
    val direction: PlayerDirection = PlayerDirection.FRONT,
    val flipX: Boolean = false
)

data class DroppedItem(
    val id: String = UUID.randomUUID().toString(),
    val type: ItemType,
    val worldPos: Offset
)

data class ResourceNode(
    val id: String = UUID.randomUUID().toString(),
    val type: String, // "APPLE_TREE"
    val worldPos: Offset,
    val itemsRemaining: Int,
    val maxItems: Int,
    val regrowTimerNanos: Long = 0L
)

data class PlayerStats(
    val health: Float = 1.0f,
    val hunger: Float = 1.0f,
    val thirst: Float = 1.0f,
    val temperature: Float = 0.5f,
    val isDead: Boolean = false
)

data class GameState(
    val playerWorldPos: Offset = Offset.Zero,
    val moveVector: Offset = Offset.Zero,
    val stats: PlayerStats = PlayerStats(),
    val playerView: PlayerView = PlayerView(),
    val gameTimeTicks: Long = 0,
    val inventory: Map<ItemType, Int> = emptyMap(),
    val isInventoryOpen: Boolean = false,
    val selectedItemForUse: ItemType? = null,
    val droppedItems: List<DroppedItem> = emptyList(),
    val resourceNodes: List<ResourceNode> = emptyList(),
    val notifications: List<String> = emptyList()
)

// --- 2. Logic (GameViewModel) ---

class GameViewModel : ViewModel() {
    private val _state = MutableStateFlow(GameState())
    val state = _state.asStateFlow()

    private val REGROW_DELAY_NANOS = 15_000_000_000L // 15秒で実がなる

    init {
        setupInitialIsland()
    }

    private fun setupInitialIsland() {
        _state.update { s ->
            s.copy(
                droppedItems = listOf(
                    DroppedItem(type = ItemType.WATER, worldPos = Offset(100f, 100f)),
                    DroppedItem(type = ItemType.APPLE, worldPos = Offset(-150f, 50f)),
                    DroppedItem(type = ItemType.APPLE, worldPos = Offset(-180f, 80f)),
                    DroppedItem(type = ItemType.WOOD, worldPos = Offset(200f, -100f)),
                    DroppedItem(type = ItemType.STONE, worldPos = Offset(50f, 250f))
                ),
                resourceNodes = listOf(
                    ResourceNode(type = "APPLE_TREE", worldPos = Offset(-300f, -300f), itemsRemaining = 3, maxItems = 3)
                )
            )
        }
    }

    fun updateMoveVector(vector: Offset) {
        if (_state.value.isInventoryOpen) return
        _state.update { it.copy(moveVector = vector) }
    }

    fun toggleInventory() {
        _state.update { it.copy(isInventoryOpen = !it.isInventoryOpen, moveVector = Offset.Zero, selectedItemForUse = null) }
    }

    fun selectItem(type: ItemType?) {
        _state.update { it.copy(selectedItemForUse = type) }
    }

    fun useItem(type: ItemType) {
        _state.update { s ->
            val currentCount = s.inventory[type] ?: 0
            if (currentCount <= 0) return@update s

            // アイテムごとの効果
            val newStats = when (type) {
                ItemType.APPLE -> s.stats.copy(hunger = (s.stats.hunger + 0.2f).coerceAtMost(1.0f))
                ItemType.WATER -> s.stats.copy(thirst = (s.stats.thirst + 0.3f).coerceAtMost(1.0f))
                else -> s.stats
            }

            // インベントリの更新
            val nextInventory = s.inventory.toMutableMap()
            if (currentCount > 1) {
                nextInventory[type] = currentCount - 1
            } else {
                nextInventory.remove(type)
            }

            // 通知
            val nextNotifications = s.notifications.toMutableList()
            nextNotifications.add("${type.displayName}を使用した")
            if (nextNotifications.size > 3) nextNotifications.removeAt(0)

            s.copy(
                inventory = nextInventory,
                stats = newStats,
                notifications = nextNotifications,
                selectedItemForUse = null
            )
        }
    }

    fun tick(deltaNanos: Long) {
        // インベントリが開いている場合、または死亡している場合は更新を停止
        if (_state.value.isInventoryOpen || _state.value.stats.isDead || deltaNanos <= 0L) return

        val dt = (deltaNanos / 1_000_000_000f).coerceAtMost(0.1f)

        _state.update { s ->
            // 1. 移動
            val speedPerSec = 480f
            val nextWorldPos = s.playerWorldPos + s.moveVector * (speedPerSec * dt)

            // 1.1 向きの更新
            var nextView = s.playerView
            if (s.moveVector == Offset.Zero) {
                // 移動していないときは正面画像を表示
                nextView = PlayerView(PlayerDirection.FRONT, false)
            } else {
                val move = s.moveVector
                nextView = when {
                    move.y > abs(move.x) -> PlayerView(PlayerDirection.FRONT, false) // 下
                    move.y < -abs(move.x) -> PlayerView(PlayerDirection.BACK, false) // 上
                    move.x > 0 -> PlayerView(PlayerDirection.FRONT, false) // 右
                    else -> PlayerView(PlayerDirection.FRONT, true) // 左
                }
            }

            // 2. ステータス変化
            val totalNanos = s.gameTimeTicks + deltaNanos
            val hungerDecayPerSec = 0.005f
            val thirstDecayPerSec = 0.008f
            val healthDamagePerSec = 0.05f
            
            val newHunger = (s.stats.hunger - hungerDecayPerSec * dt).coerceAtLeast(0f)
            val newThirst = (s.stats.thirst - thirstDecayPerSec * dt).coerceAtLeast(0f)
            var newHealth = s.stats.health
            if (newHunger <= 0f || newThirst <= 0f) {
                newHealth = (newHealth - healthDamagePerSec * dt).coerceAtLeast(0f)
            }
            val newTemp = (0.5f + (sin(totalNanos / 10_000_000_000f) * 0.2f)).coerceIn(0f, 1f)
            val isDead = newHealth <= 0f

            // 3. アイテム自動回収判定
            val currentInventory = s.inventory.toMutableMap()
            val remainingDroppedItems = s.droppedItems.toMutableList()
            val newNotifications = s.notifications.toMutableList()

            val collectionRange = 80f
            val itItems = remainingDroppedItems.iterator()
            while (itItems.hasNext()) {
                val item = itItems.next()
                if ((nextWorldPos - item.worldPos).getDistance() < collectionRange) {
                    currentInventory[item.type] = currentInventory.getOrDefault(item.type, 0) + 1
                    newNotifications.add("${item.type.displayName}を拾った")
                    itItems.remove()
                }
            }

            // 4. 木からの収穫 & 再成長判定
            val updatedNodes = s.resourceNodes.map { node ->
                var items = node.itemsRemaining
                var timer = node.regrowTimerNanos
                
                // 収穫判定
                if (node.type == "APPLE_TREE" && items > 0) {
                    if ((nextWorldPos - node.worldPos).getDistance() < 100f) {
                        currentInventory[ItemType.APPLE] = currentInventory.getOrDefault(ItemType.APPLE, 0) + 1
                        newNotifications.add("リンゴを収穫した")
                        items--
                        if (items == 0) timer = 0L // タイマー開始
                    }
                }
                
                // 再成長タイマー
                if (items < node.maxItems) {
                    timer += deltaNanos
                    if (timer >= REGROW_DELAY_NANOS) {
                        items = node.maxItems
                        timer = 0L
                    }
                }

                node.copy(itemsRemaining = items, regrowTimerNanos = timer)
            }

            // 通知の個数制限（最新のみ保持）
            if (newNotifications.size > 3) {
                newNotifications.removeAt(0)
            }

            s.copy(
                playerWorldPos = nextWorldPos,
                playerView = nextView,
                gameTimeTicks = totalNanos,
                inventory = currentInventory,
                droppedItems = remainingDroppedItems,
                resourceNodes = updatedNodes,
                notifications = newNotifications,
                stats = s.stats.copy(
                    hunger = newHunger, thirst = newThirst, health = newHealth, 
                    temperature = newTemp, isDead = isDead
                )
            )
        }
    }
}

// --- 3. UI Components ---

@Composable
fun ForestSurvivalGame(viewModel: GameViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        var lastTimeNanos = 0L
        while (true) {
            withFrameNanos { currentTimeNanos ->
                if (lastTimeNanos != 0L) {
                    viewModel.tick(currentTimeNanos - lastTimeNanos)
                }
                lastTimeNanos = currentTimeNanos
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color(0xFF2E7D32))) {
        val screenWidth = constraints.maxWidth.toFloat()
        val screenHeight = constraints.maxHeight.toFloat()
        val centerX = screenWidth / 2f
        val centerY = screenHeight / 2f

        // --- マップレイヤー ---
        Box(modifier = Modifier.fillMaxSize()) {
            WorldBackground(state.playerWorldPos, centerX, centerY)

            // 地面のアイテム
            state.droppedItems.forEach { item ->
                Text(
                    text = item.type.emoji,
                    fontSize = 24.sp,
                    modifier = Modifier.offset {
                        IntOffset(
                            (centerX + item.worldPos.x - state.playerWorldPos.x - 12.dp.toPx()).toInt(),
                            (centerY + item.worldPos.y - state.playerWorldPos.y - 12.dp.toPx()).toInt()
                        )
                    }
                )
            }

            // 木などのオブジェクト
            state.resourceNodes.forEach { node ->
                Box(
                    modifier = Modifier.offset {
                        IntOffset(
                            (centerX + node.worldPos.x - state.playerWorldPos.x - 50.dp.toPx()).toInt(),
                            (centerY + node.worldPos.y - state.playerWorldPos.y - 50.dp.toPx()).toInt()
                        )
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (node.itemsRemaining > 0) "🌳" else "🌱",
                        fontSize = 64.sp,
                        modifier = Modifier.alpha(if (node.type == "APPLE_TREE" && node.itemsRemaining == 0) 0.5f else 1f)
                    )
                    // リンゴの木の収穫可能バッジ（将来の画像置換用）
                    if (node.type == "APPLE_TREE" && node.itemsRemaining > 0) {
                        Text("🍎", fontSize = 16.sp, modifier = Modifier.align(Alignment.TopEnd).offset(y = 20.dp))
                    }
                }
            }
        }

        // --- プレイヤー ---
        PlayerCharacter(
            modifier = Modifier.align(Alignment.Center),
            isDead = state.stats.isDead,
            view = state.playerView
        )

        // --- UIレイヤー ---
        SurvivalHUD(state.stats)

        // 通知
        NotificationArea(state.notifications)

        // ポーチボタン
        IconButton(
            onClick = { viewModel.toggleInventory() },
            modifier = Modifier.align(Alignment.TopEnd).padding(32.dp).size(60.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape)
        ) {
            Icon(Icons.Default.Inventory, contentDescription = "Inventory", tint = Color.White)
        }

        // ジョイスティック
        Joystick(
            modifier = Modifier.align(Alignment.BottomStart).padding(40.dp),
            onMove = { viewModel.updateMoveVector(it) }
        )

        // インベントリ画面
        if (state.isInventoryOpen) {
            InventoryScreen(
                inventory = state.inventory,
                selectedItem = state.selectedItemForUse,
                onClose = { viewModel.toggleInventory() },
                onItemClick = { viewModel.selectItem(it) },
                onConfirmUse = { viewModel.useItem(it) },
                onCancelUse = { viewModel.selectItem(null) }
            )
        }

        if (state.stats.isDead) {
            DeathOverlay()
        }
    }
}

@Composable
fun InventoryScreen(
    inventory: Map<ItemType, Int>,
    selectedItem: ItemType?,
    onClose: () -> Unit,
    onItemClick: (ItemType) -> Unit,
    onConfirmUse: (ItemType) -> Unit,
    onCancelUse: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.8f),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFFF5F5F5)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("サバイバルポーチ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

                // グリッド表示 (横6列、合計60マス想定)
                val totalSlots = 60
                val itemList = inventory.toList()

                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(totalSlots) { index ->
                        val itemEntry = itemList.getOrNull(index)
                        InventorySlot(
                            itemEntry = itemEntry,
                            onClick = { itemEntry?.let { onItemClick(it.first) } }
                        )
                    }
                }
            }
        }

        // 使用確認ダイアログ
        if (selectedItem != null) {
            ItemUseDialog(
                itemType = selectedItem,
                onConfirm = { onConfirmUse(selectedItem) },
                onCancel = onCancelUse
            )
        }
    }
}

@Composable
fun InventorySlot(itemEntry: Pair<ItemType, Int>?, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .then(if (itemEntry != null) Modifier.clickable { onClick() } else Modifier)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        // マスの境界線（背景色で代用しているが、必要なら枠線を付ける）
        if (itemEntry != null) {
            val (type, count) = itemEntry
            Text(type.emoji, fontSize = 28.sp)
            Text(
                text = count.toString(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.DarkGray
            )
        } else {
            // 空のマス
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.03f))
            )
        }
    }
}

@Composable
fun ItemUseDialog(itemType: ItemType, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(text = "${itemType.displayName}を使用しますか？") },
        text = {
            val effectText = when (itemType) {
                ItemType.APPLE -> "空腹度が20%回復します。"
                ItemType.WATER -> "水分量が30%回復します。"
                else -> "効果はありません。"
            }
            Text(effectText)
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("使用する")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
fun BoxScope.NotificationArea(notifications: List<String>) {
    Column(
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 100.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        notifications.reversed().forEach { note ->
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                Text(note, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun WorldBackground(playerWorldPos: Offset, centerX: Float, centerY: Float) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFFC8E6C9)))
}

@Composable
fun PlayerCharacter(modifier: Modifier, isDead: Boolean, view: PlayerView) {
    // キャラクターの表示サイズ（ここで一括調整可能）
    val characterSize = 64.dp

    Box(
        modifier = modifier
            .size(characterSize)
            .graphicsLayer(scaleX = if (view.flipX) -1f else 1f),
        contentAlignment = Alignment.Center
    ) {
        if (isDead) {
            Text("💀", fontSize = 36.sp)
        } else {
            Image(
                painter = painterResource(
                    id = if (view.direction == PlayerDirection.FRONT) R.drawable.character_front else R.drawable.character_back
                ),
                contentDescription = "Player",
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun SurvivalHUD(stats: PlayerStats) {
    Column(
        modifier = Modifier.padding(32.dp).background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.width(160.dp)) {
                StatusGauge("HP", stats.health, Color(0xFF8BC34A))
                Spacer(modifier = Modifier.height(8.dp))
                StatusGauge("HG", stats.hunger, Color(0xFFFFEB3B))
            }
            Spacer(modifier = Modifier.width(20.dp))
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { stats.thirst },
                    modifier = Modifier.size(52.dp),
                    color = Color(0xFF29B6F6),
                    strokeWidth = 6.dp,
                    trackColor = Color.White.copy(alpha = 0.2f)
                )
                Text("💧", fontSize = 16.sp)
            }
        }
    }
}

@Composable
fun StatusGauge(label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, color = Color.White, fontSize = 10.sp, modifier = Modifier.width(24.dp))
        LinearProgressIndicator(
            progress = { value },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = color,
            trackColor = Color.White.copy(alpha = 0.2f)
        )
    }
}

@Composable
fun Joystick(modifier: Modifier, onMove: (Offset) -> Unit) {
    var basePosition by remember { mutableStateOf<Offset?>(null) }
    var stickOffset by remember { mutableStateOf(Offset.Zero) }
    val maxRadiusPx = with(LocalDensity.current) { 70.dp.toPx() }

    Box(
        modifier = modifier.size(180.dp).pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change: PointerInputChange = event.changes.first()
                    if (change.pressed) {
                        if (basePosition == null) basePosition = change.position
                        val dragOffset = change.position - basePosition!!
                        val distance = dragOffset.getDistance()
                        val clampedDistance = min(distance, maxRadiusPx)
                        val normalized = if (distance > 0) dragOffset / distance else Offset.Zero
                        stickOffset = normalized * clampedDistance
                        onMove(normalized * (clampedDistance / maxRadiusPx))
                        change.consume()
                    } else {
                        basePosition = null
                        stickOffset = Offset.Zero
                        onMove(Offset.Zero)
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.1f), CircleShape))
        Box(
            modifier = Modifier.offset { IntOffset(stickOffset.x.roundToInt(), stickOffset.y.roundToInt()) }
                .size(60.dp).align(Alignment.Center).background(Color.White.copy(alpha = 0.4f), CircleShape)
        )
    }
}

@Composable
fun DeathOverlay() {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("絶命しました", color = Color.Red, fontSize = 40.sp)
            Text("サバイバル終了", color = Color.White, fontSize = 16.sp)
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KKappTheme {
                Surface(modifier = Modifier.fillMaxSize()) { ForestSurvivalGame() }
            }
        }
    }
}
