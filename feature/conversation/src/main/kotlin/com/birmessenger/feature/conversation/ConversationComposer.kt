package com.birmessenger.feature.conversation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
internal fun ConversationComposer(
    state: ConversationUiState,
    onAttach: (PendingAttachment?) -> Unit,
    onClearContext: () -> Unit,
    onSend: (ComposerSendParams) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var emailSubject by remember { mutableStateOf("") }
    var emailCc by remember { mutableStateOf("") }
    var emailBcc by remember { mutableStateOf("") }
    var pgpMode by remember { mutableStateOf("PGP_MIME") }
    val protocol = state.activeConversation?.protocol

    Column(modifier = Modifier.fillMaxWidth().padding(BirSpacing.Small)) {
        state.replyTo?.let { reply ->
            ComposerBanner("Replying to: ${reply.bodyText.take(PREVIEW_MAX)}", onClearContext)
        }
        state.editingMessage?.let { editing ->
            ComposerBanner("Editing message", onClearContext)
            if (text.isEmpty()) text = editing.bodyText
        }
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
            val emailState = EmailFieldsState(emailSubject, emailCc, emailBcc, pgpMode)
            EmailComposerFields(
                fields = emailState,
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
        ComposerInputRow(
            text = text,
            hasAttachment = state.pendingAttachment != null,
            onTextChange = { text = it },
            onAttach = onAttach,
            onSubmit = {
                val extras = buildEmailExtras(protocol, emailSubject, emailCc, emailBcc, pgpMode)
                onSend(ComposerSendParams(text, extras))
                text = ""
                emailSubject = ""
                emailCc = ""
                emailBcc = ""
            },
        )
    }
}

@Composable
private fun ComposerInputRow(
    text: String,
    hasAttachment: Boolean,
    onTextChange: (String) -> Unit,
    onAttach: (PendingAttachment?) -> Unit,
    onSubmit: () -> Unit,
) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordStartMs by remember { mutableLongStateOf(0L) }
    var cameraFile by remember { mutableStateOf<File?>(null) }

    val fileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let { copyUriToCache(context, it)?.let(onAttach) }
        }
    val cameraLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val file = cameraFile
            if (ok && file != null && file.exists()) {
                onAttach(PendingAttachment(file.absolutePath, "image/jpeg", file.name))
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

    val isRecording = recorder != null
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }) {
            Icon(Icons.Outlined.AttachFile, contentDescription = "Attach file")
        }
        IconButton(
            onClick = {
                val file = File(context.cacheDir, "cam_${UUID.randomUUID()}.jpg")
                cameraFile = file
                val uri =
                    runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    }.getOrNull()
                if (uri != null) cameraLauncher.launch(uri)
            },
        ) {
            Icon(Icons.Outlined.CameraAlt, contentDescription = "Take photo")
        }
        IconButton(
            onClick = {
                if (isRecording) {
                    finishRecording(recorder, recordingFile, recordStartMs)?.let(onAttach)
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
            },
        ) {
            Icon(
                if (isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                contentDescription = if (isRecording) "Stop recording" else "Record voice note",
            )
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = {
                Text(
                    if (isRecording) "Recording voice note..." else "Message",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.weight(1f),
            maxLines = 4,
        )
        Spacer(modifier = Modifier.width(BirSpacing.XSmall))
        IconButton(onClick = onSubmit, enabled = text.isNotBlank() || hasAttachment) {
            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
        }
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

@Composable
private fun ComposerBanner(
    label: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(bottom = BirSpacing.XSmall),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = BirSpacing.Small, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Cancel") }
        }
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
        val ext = mime.substringAfter('/', "bin").take(8)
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
private const val GSM_SINGLE = 153
private const val UCS2_SINGLE = 67
