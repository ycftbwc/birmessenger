package com.birmessenger.feature.conversation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.birmessenger.core.designsystem.BirSpacing
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import java.io.File
import java.util.UUID

data class ComposerSendParams(
    val text: String,
    val extras: Map<String, String>,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversationComposer(
    state: ConversationUiState,
    onAttach: (PendingAttachment?) -> Unit,
    onClearContext: () -> Unit,
    onDraftChange: (String) -> Unit,
    onOpenTools: () -> Unit,
    onScheduleSms: (String, Long) -> Unit,
    onSend: (ComposerSendParams) -> Unit,
) {
    val convKey = state.activeConversation?.id
    var text by remember(convKey) { mutableStateOf(state.draftText) }
    var emailSubject by remember { mutableStateOf("") }
    var emailCc by remember { mutableStateOf("") }
    var emailBcc by remember { mutableStateOf("") }
    var pgpMode by remember { mutableStateOf("PGP_MIME") }
    var showEmojiBar by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    val protocol = state.activeConversation?.protocol

    LaunchedEffect(state.editingMessage) {
        state.editingMessage?.let { text = it.bodyText }
    }

    val contextPreview =
        when {
            state.editingMessage != null -> "Editing message"
            state.replyTo != null -> "Replying to: ${state.replyTo.bodyText.take(PREVIEW_MAX)}"
            else -> null
        }

    Column(modifier = Modifier.fillMaxWidth().padding(BirSpacing.Small)) {
        state.pendingAttachment?.let { attach ->
            InputChip(
                selected = true,
                onClick = { onAttach(null) },
                label = {
                    Text(
                        "${attach.fileName} (${attach.mimeType})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = "Remove attachment") },
            )
        }
        if (protocol == ProtocolType.EMAIL) {
            EmailComposerFields(
                fields = EmailFieldsState(emailSubject, emailCc, emailBcc, pgpMode),
                onChange = { next ->
                    emailSubject = next.subject
                    emailCc = next.cc
                    emailBcc = next.bcc
                    pgpMode = next.pgpMode
                },
            )
        }
        if (protocol == ProtocolType.SMS) {
            SmsStatusAndCounter(text, state.activeConversation?.encryptionLevel ?: SecurityLevel.PLAINTEXT)
        }
        if (showEmojiBar) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.XSmall),
            ) {
                QUICK_EMOJIS.forEach { emoji ->
                    TextButton(onClick = {
                        text += emoji
                        onDraftChange(text)
                    }) {
                        Text(emoji, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        PillComposerRow(
            inputState =
                ComposerInputState(
                    text = text,
                    hasAttachment = state.pendingAttachment != null,
                    contextPreview = contextPreview,
                    isEditing = state.editingMessage != null,
                ),
            showAttachSheet = showAttachSheet,
            callbacks =
                ComposerRowCallbacks(
                    onToggleEmoji = { showEmojiBar = !showEmojiBar },
                    onOpenAttach = { showAttachSheet = true },
                    onDismissAttach = { showAttachSheet = false },
                    onClearContext = onClearContext,
                    onTextChange = {
                        text = it
                        onDraftChange(it)
                    },
                    onAttach = onAttach,
                    onOpenTools = onOpenTools,
                    onScheduleSms = {
                        if (text.isNotBlank()) {
                            onScheduleSms(text, SCHEDULE_ONE_HOUR_MIN)
                            text = ""
                            onDraftChange("")
                        }
                    },
                    onSubmit = {
                        val extras = buildEmailExtras(protocol, emailSubject, emailCc, emailBcc, pgpMode)
                        onSend(ComposerSendParams(text, extras))
                        text = ""
                        emailSubject = ""
                        emailCc = ""
                        emailBcc = ""
                        showEmojiBar = false
                    },
                ),
        )
    }
}

private data class ComposerInputState(
    val text: String,
    val hasAttachment: Boolean,
    val contextPreview: String?,
    val isEditing: Boolean,
)

private data class ComposerRowCallbacks(
    val onToggleEmoji: () -> Unit,
    val onOpenAttach: () -> Unit,
    val onDismissAttach: () -> Unit,
    val onClearContext: () -> Unit,
    val onTextChange: (String) -> Unit,
    val onAttach: (PendingAttachment?) -> Unit,
    val onOpenTools: () -> Unit,
    val onScheduleSms: () -> Unit,
    val onSubmit: () -> Unit,
)

@Composable
private fun PillComposerRow(
    inputState: ComposerInputState,
    showAttachSheet: Boolean,
    callbacks: ComposerRowCallbacks,
) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordStartMs by remember { mutableLongStateOf(0L) }
    var cameraFile by remember { mutableStateOf<File?>(null) }

    val fileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { copyUriToCache(context, it)?.let(callbacks.onAttach) }
        }
    val cameraLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val file = cameraFile
            if (ok && file != null && file.exists()) {
                callbacks.onAttach(PendingAttachment(file.absolutePath, "image/jpeg", file.name))
            }
        }
    val micPermLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val started = startVoiceRecording(context)
                recorder = started?.first
                recordingFile = started?.second
                recordStartMs = System.currentTimeMillis()
            }
        }
    val launchCamera: () -> Unit = {
        val file = File(context.cacheDir, "cam_${UUID.randomUUID()}.jpg")
        cameraFile = file
        val uri =
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
        if (uri != null) cameraLauncher.launch(uri)
    }
    val toggleVoice: () -> Unit = {
        if (recorder != null) {
            finishRecording(recorder, recordingFile, recordStartMs)?.let(callbacks.onAttach)
            recorder = null
            recordingFile = null
        } else if (hasMicPermission(context)) {
            val started = startVoiceRecording(context)
            recorder = started?.first
            recordingFile = started?.second
            recordStartMs = System.currentTimeMillis()
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isRecording = recorder != null
    val canSend = inputState.text.isNotBlank() || inputState.hasAttachment

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        PillInputSurface(
            inputState = inputState,
            isRecording = isRecording,
            canSend = canSend,
            callbacks =
                PillInputCallbacks(
                    onToggleEmoji = callbacks.onToggleEmoji,
                    onClearContext = callbacks.onClearContext,
                    onTextChange = callbacks.onTextChange,
                    onOpenAttach = callbacks.onOpenAttach,
                    onLaunchCamera = launchCamera,
                ),
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(BirSpacing.XSmall))
        ComposerActionFab(
            isRecording = isRecording,
            canSend = canSend,
            onClick = { if (canSend && !isRecording) callbacks.onSubmit() else toggleVoice() },
        )
    }

    if (showAttachSheet) {
        AttachmentBottomSheet(
            onDismiss = callbacks.onDismissAttach,
            onPickFile = {
                callbacks.onDismissAttach()
                fileLauncher.launch(arrayOf("*/*"))
            },
            onCamera = {
                callbacks.onDismissAttach()
                launchCamera()
            },
            onVoice = {
                callbacks.onDismissAttach()
                toggleVoice()
            },
            onSchedule = {
                callbacks.onDismissAttach()
                callbacks.onScheduleSms()
            },
            onTools = {
                callbacks.onDismissAttach()
                callbacks.onOpenTools()
            },
        )
    }
}

private data class PillInputCallbacks(
    val onToggleEmoji: () -> Unit,
    val onClearContext: () -> Unit,
    val onTextChange: (String) -> Unit,
    val onOpenAttach: () -> Unit,
    val onLaunchCamera: () -> Unit,
)

@Composable
private fun PillInputSurface(
    inputState: ComposerInputState,
    isRecording: Boolean,
    canSend: Boolean,
    callbacks: PillInputCallbacks,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = COMPOSER_ALPHA),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(PILL_RADIUS_DP.dp),
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            inputState.contextPreview?.let { preview ->
                ComposerContextStrip(
                    label = preview,
                    isEditing = inputState.isEditing,
                    onDismiss = callbacks.onClearContext,
                )
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(horizontal = BirSpacing.XSmall, vertical = BirSpacing.XSmall),
            ) {
                IconButton(onClick = callbacks.onToggleEmoji, modifier = Modifier.size(COMPOSER_BTN_DP.dp)) {
                    Icon(Icons.Outlined.Mood, contentDescription = "Emoji")
                }
                Box(modifier = Modifier.weight(1f).padding(vertical = BirSpacing.Small)) {
                    if (inputState.text.isEmpty()) {
                        Text(
                            if (isRecording) "Recording voice note..." else "Message",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = inputState.text,
                        onValueChange = callbacks.onTextChange,
                        maxLines = 4,
                        textStyle =
                            MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                IconButton(onClick = callbacks.onOpenAttach, modifier = Modifier.size(COMPOSER_BTN_DP.dp)) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = "Attach")
                }
                if (!canSend && !isRecording) {
                    IconButton(onClick = callbacks.onLaunchCamera, modifier = Modifier.size(COMPOSER_BTN_DP.dp)) {
                        Icon(Icons.Outlined.CameraAlt, contentDescription = "Camera")
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerContextStrip(
    label: String,
    isEditing: Boolean,
    onDismiss: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = BirSpacing.Medium, end = BirSpacing.XSmall, top = BirSpacing.XSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small),
    ) {
        Icon(
            imageVector = if (isEditing) Icons.Outlined.Edit else Icons.AutoMirrored.Outlined.Reply,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(CONTEXT_ICON_DP.dp),
        )
        Box(
            modifier =
                Modifier
                    .width(CONTEXT_BAR_DP.dp)
                    .height(CONTEXT_BAR_HEIGHT_DP.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(CONTEXT_CLOSE_DP.dp)) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = "Cancel",
                modifier = Modifier.size(CONTEXT_ICON_DP.dp),
            )
        }
    }
}

@Composable
private fun ComposerActionFab(
    isRecording: Boolean,
    canSend: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) FAB_PRESSED_SCALE else 1f,
        animationSpec = spring(dampingRatio = FAB_SPRING_DAMPING, stiffness = FAB_SPRING_STIFFNESS),
        label = "composerFabScale",
    )
    Surface(
        color = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        shape = CircleShape,
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = Modifier.size(BirSpacing.MinTouchTarget).scale(scale),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector =
                    when {
                        isRecording -> Icons.Outlined.Stop
                        canSend -> Icons.AutoMirrored.Outlined.Send
                        else -> Icons.Outlined.Mic
                    },
                contentDescription =
                    when {
                        isRecording -> "Stop recording"
                        canSend -> "Send"
                        else -> "Record voice note"
                    },
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AttachmentBottomSheet(
    onDismiss: () -> Unit,
    onPickFile: () -> Unit,
    onCamera: () -> Unit,
    onVoice: () -> Unit,
    onSchedule: () -> Unit,
    onTools: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(BirSpacing.Large)
                    .padding(bottom = BirSpacing.Large),
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.XLarge, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Large),
        ) {
            AttachActionTile(Icons.Outlined.InsertDriveFile, "Document", Color(COLOR_DOC_ARGB), onPickFile)
            AttachActionTile(Icons.Outlined.CameraAlt, "Camera", Color(COLOR_CAM_ARGB), onCamera)
            AttachActionTile(Icons.Outlined.Mic, "Voice", Color(COLOR_VOICE_ARGB), onVoice)
            AttachActionTile(Icons.Outlined.Schedule, "Schedule", Color(COLOR_SCHED_ARGB), onSchedule)
            AttachActionTile(Icons.Outlined.Build, "Tools", Color(COLOR_TOOLS_ARGB), onTools)
        }
    }
}

@Composable
private fun AttachActionTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier =
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(tint),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White)
        }
        Spacer(modifier = Modifier.size(BirSpacing.XSmall))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
    }
}

private data class EmailFieldsState(
    val subject: String,
    val cc: String,
    val bcc: String,
    val pgpMode: String,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmailComposerFields(
    fields: EmailFieldsState,
    onChange: (EmailFieldsState) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall)) {
        OutlinedTextField(
            value = fields.subject,
            onValueChange = { onChange(fields.copy(subject = it)) },
            label = { Text("Subject") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(BirSpacing.Small)) {
            OutlinedTextField(
                value = fields.cc,
                onValueChange = { onChange(fields.copy(cc = it)) },
                label = { Text("Cc") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = fields.bcc,
                onValueChange = { onChange(fields.copy(bcc = it)) },
                label = { Text("Bcc") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.XSmall),
        ) {
            listOf("PGP_MIME", "INLINE", "NONE").forEach { mode ->
                FilterChip(
                    selected = fields.pgpMode == mode,
                    onClick = { onChange(fields.copy(pgpMode = mode)) },
                    label = { Text(mode, maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

@Composable
private fun SmsStatusAndCounter(
    text: String,
    level: SecurityLevel,
) {
    val segs =
        if (text.isEmpty()) {
            0
        } else {
            val perSeg = if (text.all { it.code <= MAX_ASCII_CODE }) GSM_SINGLE else UCS2_SINGLE
            (text.length + perSeg - 1) / perSeg
        }
    val warning =
        if (level == SecurityLevel.PLAINTEXT) {
            "Plain SMS (unencrypted carrier text)"
        } else {
            "Encrypted SMS (~2-3x segment overhead)"
        }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Small),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            warning,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = BirSpacing.Small),
        )
        Text(
            "${text.length} chars · $segs seg",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun buildEmailExtras(
    protocol: ProtocolType?,
    subject: String,
    cc: String,
    bcc: String,
    pgpMode: String,
): Map<String, String> =
    if (protocol != ProtocolType.EMAIL) {
        emptyMap()
    } else {
        buildMap {
            if (subject.isNotBlank()) put("subject", subject)
            if (cc.isNotBlank()) put("cc", cc)
            if (bcc.isNotBlank()) put("bcc", bcc)
            put("pgp_mode", pgpMode)
        }
    }

private fun finishRecording(
    recorder: MediaRecorder?,
    file: File?,
    startMs: Long,
): PendingAttachment? {
    runCatching { recorder?.stop() }
    recorder?.release()
    if (file == null || !file.exists()) return null
    val dur = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
    return PendingAttachment(file.absolutePath, "audio/mp4", file.name, dur)
}

private fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun copyUriToCache(
    context: Context,
    uri: Uri,
): PendingAttachment? =
    runCatching {
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val ext = mime.substringAfter('/', "bin").take(MAX_EXT_LEN)
        val out = File(context.cacheDir, "att_${UUID.randomUUID()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        PendingAttachment(out.absolutePath, mime, out.name)
    }.getOrNull()

@Suppress("DEPRECATION")
private fun startVoiceRecording(context: Context): Pair<MediaRecorder, File>? =
    runCatching {
        val file = File(context.cacheDir, "voice_${UUID.randomUUID()}.m4a")
        val rec =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
        rec.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        rec to file
    }.getOrNull()

private const val PREVIEW_MAX = 48
private const val MAX_ASCII_CODE = 127
private const val GSM_SINGLE = 160
private const val UCS2_SINGLE = 70
private const val PILL_RADIUS_DP = 26
private const val COMPOSER_ALPHA = 0.94f
private const val COMPOSER_BTN_DP = 40
private const val CONTEXT_ICON_DP = 18
private const val CONTEXT_BAR_DP = 3
private const val CONTEXT_BAR_HEIGHT_DP = 22
private const val CONTEXT_CLOSE_DP = 30
private const val FAB_PRESSED_SCALE = 0.92f
private const val FAB_SPRING_DAMPING = 0.7f
private const val FAB_SPRING_STIFFNESS = 600f
private const val SCHEDULE_ONE_HOUR_MIN = 60L
private const val MAX_EXT_LEN = 8
private const val COLOR_DOC_ARGB = 0xFF7F66FF
private const val COLOR_CAM_ARGB = 0xFFFF2E74
private const val COLOR_VOICE_ARGB = 0xFFEE7B30
private const val COLOR_SCHED_ARGB = 0xFF00A884
private const val COLOR_TOOLS_ARGB = 0xFF2B6CB0
private val QUICK_EMOJIS = listOf("😀", "😂", "❤️", "👍", "🙏", "🔥", "🎉", "😢", "😮", "🤝")
