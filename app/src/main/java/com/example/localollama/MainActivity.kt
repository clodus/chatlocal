package com.example.localollama

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LocalOllamaApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalOllamaApp(viewModel: ChatViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    var inputText by remember { mutableStateOf("") }
    var showModelSheet by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var conversationToRename by remember { mutableStateOf<ChatConversation?>(null) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // Détection précise du glissement manuel pour ne pas bloquer l'utilisateur s'il remonte lire
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    var autoScrollEnabled by remember { mutableStateOf(true) }

    LaunchedEffect(isUserDragging, listState.canScrollForward) {
        if (isUserDragging) {
            autoScrollEnabled = !listState.canScrollForward
        } else if (!listState.canScrollForward) {
            autoScrollEnabled = true
        }
    }

    // Réactiver le suivi automatique vers le bas à chaque nouveau message ou changement de discussion
    LaunchedEffect(uiState.currentConversationId, uiState.messages.size) {
        autoScrollEnabled = true
    }

    // Défilement instantané jusqu'à l'ancre tout en bas à chaque nouveau jeton généré
    val lastMsgContent = uiState.messages.lastOrNull()?.content
    val lastMsgStats = uiState.messages.lastOrNull()?.stats
    LaunchedEffect(
        uiState.currentConversationId,
        uiState.messages.size,
        lastMsgContent,
        lastMsgStats,
        autoScrollEnabled
    ) {
        if (autoScrollEnabled && uiState.messages.isNotEmpty()) {
            val bottomAnchorIndex = uiState.messages.size
            listState.scrollToItem(bottomAnchorIndex)
            withFrameNanos { }
            if (autoScrollEnabled && uiState.messages.isNotEmpty()) {
                listState.scrollToItem(uiState.messages.size)
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            showModelSheet = false
            viewModel.importModel(uri)
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.attachFile(uri)
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.attachFile(uri)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ConversationHistoryDrawer(
                conversations = uiState.conversations,
                currentConversationId = uiState.currentConversationId,
                onNewChat = {
                    viewModel.createNewConversation()
                    coroutineScope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    coroutineScope.launch { drawerState.close() }
                },
                onRenameConversation = { conv ->
                    conversationToRename = conv
                },
                onDeleteConversation = { id ->
                    viewModel.deleteConversation(id)
                },
                onClearAll = {
                    viewModel.clearAllHistory()
                    coroutineScope.launch { drawerState.close() }
                }
            )
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = {
                            coroutineScope.launch { drawerState.open() }
                        }) {
                            Icon(Icons.Default.Menu, contentDescription = "Historique des discussions")
                        }
                    },
                    title = {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showModelSheet = true }
                                .padding(vertical = 4.dp, horizontal = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = uiState.activeModel?.name ?: "Choisir un modèle",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Changer de modèle"
                                )
                            }
                            Text(
                                text = uiState.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.createNewConversation() },
                            enabled = !uiState.isBusy
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Nouvelle discussion")
                        }
                        IconButton(onClick = { showSettingsDialog = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Paramètres Modelfile")
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
            ) {
                if (uiState.isBusy || uiState.isProcessingAttachment) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                uiState.error?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                if (uiState.activeModel == null && !uiState.isBusy) {
                    EmptyModelOnboarding(
                        onImportClick = { modelPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.messages.isEmpty() && !uiState.isBusy) {
                                item(key = "empty_welcome") {
                                    Box(
                                        modifier = Modifier
                                            .fillParentMaxSize()
                                            .padding(24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Modèle local prêt (100 % hors-ligne).
Posez une question ou joignez une image / un PDF avec le bouton + !",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            items(uiState.messages, key = { it.id }) { message ->
                                MessageBubble(
                                    message = message,
                                    isStreaming = uiState.isGenerating && message.id == uiState.messages.lastOrNull()?.id
                                )
                            }

                            // Ancre de bas de liste garantissant que le défilement suit toute la hauteur de la bulle IA
                            item(key = "bottom_anchor") {
                                Spacer(modifier = Modifier.height(2.dp))
                            }
                        }

                        // Bouton flottant pour redescendre si l'utilisateur a remonté la conversation
                        if (!autoScrollEnabled && listState.canScrollForward && uiState.messages.isNotEmpty()) {
                            SmallFloatingActionButton(
                                onClick = {
                                    autoScrollEnabled = true
                                    coroutineScope.launch {
                                        if (uiState.messages.isNotEmpty()) {
                                            listState.scrollToItem(uiState.messages.size)
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(12.dp),
                                shape = CircleShape,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Aller en bas"
                                )
                            }
                        }
                    }
                }

                // Barre inférieure : Aperçu pièce jointe + Saisie + Bouton Envoyer / Stop
                Surface(
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        uiState.pendingAttachment?.let { attachment ->
                            PendingAttachmentBar(
                                attachment = attachment,
                                onRemove = { viewModel.clearPendingAttachment() }
                            )
                        }

                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                FilledTonalIconButton(
                                    onClick = { showAttachMenu = true },
                                    enabled = uiState.activeModel != null &&
                                            !uiState.isBusy &&
                                            !uiState.isProcessingAttachment
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Joindre une image ou un document")
                                }

                                DropdownMenu(
                                    expanded = showAttachMenu,
                                    onDismissRequest = { showAttachMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("🖼 Joindre une image (OCR & Vision)") },
                                        onClick = {
                                            showAttachMenu = false
                                            imagePicker.launch(arrayOf("image/*"))
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("📄 Joindre un document (PDF, DOCX, TXT...)") },
                                        onClick = {
                                            showAttachMenu = false
                                            documentPicker.launch(
                                                arrayOf(
                                                    "application/pdf",
                                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                                    "text/*",
                                                    "application/json",
                                                    "application/xml",
                                                    "*/*"
                                                )
                                            )
                                        }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = {
                                    Text(
                                        if (uiState.pendingAttachment != null) {
                                            "Question sur la pièce jointe (ou envoyer)..."
                                        } else {
                                            "Envoyer un message en local..."
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                maxLines = 4,
                                enabled = uiState.activeModel != null && !uiState.isBusy,
                                shape = RoundedCornerShape(20.dp)
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            if (uiState.isGenerating) {
                                // Bouton STOP immédiat pendant la génération
                                FilledIconButton(
                                    onClick = { viewModel.stopGeneration() },
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(MaterialTheme.colorScheme.onError)
                                    )
                                }
                            } else {
                                val canSend = (inputText.isNotBlank() || uiState.pendingAttachment != null) &&
                                        uiState.activeModel != null &&
                                        !uiState.isBusy &&
                                        !uiState.isProcessingAttachment

                                FilledIconButton(
                                    onClick = {
                                        val prompt = inputText
                                        inputText = ""
                                        autoScrollEnabled = true
                                        viewModel.sendMessage(prompt)
                                    },
                                    enabled = canSend
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Tiroir bas de gestion des modèles locaux
    if (showModelSheet) {
        ModalBottomSheet(onDismissRequest = { showModelSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Modèles locaux installés",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { modelPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Importer (.task / .bin)")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (uiState.installedModels.isEmpty()) {
                    Text(
                        text = "Aucun fichier modèle trouvé dans le stockage interne.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    uiState.installedModels.forEach { file ->
                        val isSelected = file == uiState.activeModel
                        val sizeMb = file.length() / (1024 * 1024)
                        ListItem(
                            headlineContent = { Text(file.name, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text("$sizeMb Mo • Stockage local") },
                            leadingContent = {
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "Actif",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            trailingContent = {
                                IconButton(onClick = { viewModel.deleteModel(file) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Supprimer")
                                }
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    showModelSheet = false
                                    viewModel.selectModel(file)
                                }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Boîte de dialogue pour renommer une discussion
    conversationToRename?.let { target ->
        var newTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { conversationToRename = null },
            title = { Text("Renommer la conversation") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    label = { Text("Titre") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renameConversation(target.id, newTitle)
                    conversationToRename = null
                }) {
                    Text("Enregistrer")
                }
            },
            dismissButton = {
                TextButton(onClick = { conversationToRename = null }) {
                    Text("Annuler")
                }
            }
        )
    }

    // Paramètres du modèle (System Prompt, Température, Top-K)
    if (showSettingsDialog) {
        var sysPrompt by remember { mutableStateOf(uiState.systemPrompt) }
        var temp by remember { mutableFloatStateOf(uiState.temperature) }
        var topK by remember { mutableFloatStateOf(uiState.topK.toFloat()) }

        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("Configuration du modèle") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = sysPrompt,
                        onValueChange = { sysPrompt = it },
                        label = { Text("System Prompt") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Column {
                        Text("Température : ${String.format(Locale.US, "%.2f", temp)}")
                        Slider(
                            value = temp,
                            onValueChange = { temp = it },
                            valueRange = 0.05f..1.2f
                        )
                    }
                    Column {
                        Text("Top-K : ${topK.toInt()}")
                        Slider(
                            value = topK,
                            onValueChange = { topK = it },
                            valueRange = 1f..100f
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateParameters(sysPrompt, temp, topK.toInt())
                    showSettingsDialog = false
                }) {
                    Text("Appliquer")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Annuler")
                }
            }
        )
    }
}

@Composable
fun ConversationHistoryDrawer(
    conversations: List<ChatConversation>,
    currentConversationId: String?,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (ChatConversation) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    ModalDrawerSheet(modifier = Modifier.widthIn(max = 310.dp)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Historique",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalButton(onClick = onNewChat) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nouveau")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(conversations, key = { it.id }) { conv ->
                    val isSelected = conv.id == currentConversationId
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectConversation(conv.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${dateFormat.format(Date(conv.updatedAt))} • ${conv.messageCount} msg",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onRenameConversation(conv) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Renommer",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteConversation(conv.id) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Supprimer",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (conversations.size > 1 || (conversations.firstOrNull()?.messageCount ?: 0) > 0) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                TextButton(
                    onClick = onClearAll,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Effacer tout l'historique")
                }
            }
        }
    }
}

@Composable
fun PendingAttachmentBar(
    attachment: PendingAttachment,
    onRemove: () -> Unit
) {
    val previewBitmap = remember(attachment.localPreviewPath) {
        attachment.localPreviewPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (attachment.type == AttachmentType.IMAGE) "IMG" else "DOC",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = attachment.summaryBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = "Retirer la pièce jointe")
            }
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage, isStreaming: Boolean) {
    val alignment = if (message.isUser) Alignment.CenterEnd else Alignment.CenterStart
    val bgColor = if (message.isUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (message.isUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val attachedBitmap = remember(message.attachmentPreviewPath) {
        message.attachmentPreviewPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        }
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
        Column(
            modifier = Modifier
                .widthIn(max = 325.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (message.isUser) 16.dp else 4.dp,
                        bottomEnd = if (message.isUser) 4.dp else 16.dp
                    )
                )
                .background(bgColor)
                .padding(12.dp)
        ) {
            // Affichage de l'image jointe ou du badge document dans la bulle
            if (attachedBitmap != null) {
                Image(
                    bitmap = attachedBitmap,
                    contentDescription = message.attachmentName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 190.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Spacer(modifier = Modifier.height(8.dp))
            } else if (!message.attachmentName.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "📄 ${message.attachmentName}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            val displayText = if (isStreaming) "${message.content} ▍" else message.content
            Text(
                text = displayText.ifEmpty { "..." },
                color = textColor,
                style = MaterialTheme.typography.bodyLarge
            )
            message.stats?.let { stats ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor.copy(alpha = 0.7f)
                )
            }
        }
    }
}

@Composable
fun EmptyModelOnboarding(onImportClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Aucun LLM local détecté",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Importez un modèle léger (.task / .bin / .litertlm) déjà téléchargé sur votre téléphone, ou placez-le dans app/src/main/assets/models/ avant de compiler.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onImportClick) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Importer un modèle local (.task)")
        }
    }
}
