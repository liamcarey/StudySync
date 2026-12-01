package com.example.studysync

import android.Manifest

import android.content.Context

import android.content.pm.PackageManager

import android.hardware.Sensor

import android.hardware.SensorEvent

import android.hardware.SensorEventListener

import android.hardware.SensorManager

import android.media.MediaRecorder

import android.media.MediaPlayer

import android.net.Uri

import android.os.Build

import android.util.Base64

import android.widget.VideoView

import androidx.activity.compose.BackHandler

import androidx.activity.compose.rememberLauncherForActivityResult

import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.lazy.LazyColumn

import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.material3.*

import androidx.compose.runtime.*

import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.unit.dp

import androidx.compose.ui.viewinterop.AndroidView

import androidx.core.content.ContextCompat

import androidx.core.content.FileProvider

import io.socket.client.IO

import io.socket.client.Socket

import kotlinx.coroutines.*

import org.json.JSONObject

import java.io.File

import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)

@Composable

fun ChatScreen(

    group: StudyGroup,

    token: String,

    onBack: () -> Unit

) {

    val id = group.id ?: return

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    // =====================================

    // CHAT STATE

    // =====================================

    var messages by remember {

        mutableStateOf<List<JSONObject>>(emptyList())

    }

    var draft by remember {

        mutableStateOf("")

    }

    var error by remember {

        mutableStateOf<String?>(null)

    }

    var busy by remember {

        mutableStateOf(false)

    }

    var revision by remember {

        mutableIntStateOf(0)

    }

    var connected by remember {

        mutableStateOf(false)

    }

    var playback by remember {

        mutableStateOf<File?>(null)

    }

    var audioPlayback by remember {

        mutableStateOf<File?>(null)

    }

    var light by remember {

        mutableStateOf<Float?>(null)

    }

    var groupMembers by remember(id, token) { mutableStateOf<List<GroupMember>>(emptyList()) }
    var showMembers by remember(id, token) { mutableStateOf(false) }
    var membersLoading by remember(id, token) { mutableStateOf(true) }
    var membersError by remember(id, token) { mutableStateOf<String?>(null) }
    var membersRevision by remember(id, token) { mutableIntStateOf(0) }

    val listState = rememberLazyListState()

    val recording = remember {

        File(context.cacheDir, "recording.mp4")

    }

    // =====================================

    // AUDIO RECORDING STATE

    // =====================================

    var audioRecorder by remember {

        mutableStateOf<MediaRecorder?>(null)

    }

    var isRecording by remember {

        mutableStateOf(false)

    }

    var recordingSeconds by remember {

        mutableIntStateOf(0)

    }

    var audioFile by remember {

        mutableStateOf<File?>(null)

    }

    // Recording timer

    LaunchedEffect(isRecording) {

        recordingSeconds = 0

        while (isRecording) {

            delay(1000)

            recordingSeconds++

        }

    }

    // Release microphone when leaving chat

    DisposableEffect(Unit) {

        onDispose {

            audioRecorder?.let { recorder ->

                runCatching {

                    recorder.stop()

                }

                runCatching {

                    recorder.release()

                }

            }

            audioFile?.delete()

        }

    }

    // =====================================

    // SEND TEXT MESSAGE

    // =====================================

    fun send(kind: String, body: String) {

        if (busy) return

        busy = true

        scope.launch {

            try {

                withContext(Dispatchers.IO) {

                    StudySyncApi.sendMessage(

                        id,

                        token,

                        kind,

                        body

                    )

                }

                if (kind == "TEXT") {

                    draft = ""

                }

                revision++

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                error = e.message ?: "Send failed"

            } finally {

                busy = false

            }

        }

    }

    // =====================================

    // UPLOAD VIDEO OR MEDIA FILE

    // =====================================

    fun upload(uri: Uri, kind: String) {

        if (busy) return

        busy = true

        scope.launch {

            try {

                val body = withContext(Dispatchers.IO) {

                    context.contentResolver

                        .openInputStream(uri)

                        ?.use { stream ->

                            val out =

                                java.io.ByteArrayOutputStream()

                            val buffer = ByteArray(8192)

                            while (true) {

                                val n = stream.read(buffer)

                                if (n < 0) break

                                require(

                                    out.size() + n <=

                                            12 * 1024 * 1024

                                ) {

                                    "Recording exceeds 12 MB"

                                }

                                out.write(buffer, 0, n)

                            }

                            Base64.encodeToString(

                                out.toByteArray(),

                                Base64.NO_WRAP

                            )

                        } ?: throw IllegalStateException(

                        "Cannot read recording"

                    )

                }

                withContext(Dispatchers.IO) {

                    StudySyncApi.sendMessage(

                        id,

                        token,

                        kind,

                        body

                    )

                }

                revision++

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                error = e.message ?: "Media upload failed"

            } finally {

                busy = false

                if (kind == "VIDEO") {

                    recording.delete()

                }

            }

        }

    }

    // =====================================

    // VIDEO RECORDING

    // =====================================

    val video = rememberLauncherForActivityResult(

        ActivityResultContracts.CaptureVideo()

    ) { ok ->

        if (ok) {

            try {

                val uri = FileProvider.getUriForFile(

                    context,

                    "${context.packageName}.files",

                    recording

                )

                upload(uri, "VIDEO")

            } catch (e: Exception) {

                error = e.message ?: "Video upload failed"

            }

        } else {

            recording.delete()

        }

    }

    // =====================================

    // START NATIVE AUDIO RECORDING

    // =====================================

    fun startAudioRecording() {

        if (isRecording || busy) return

        var recorder: MediaRecorder? = null

        val file = File(

            context.cacheDir,

            "voice-${UUID.randomUUID()}.m4a"

        )

        try {

            recorder =

                if (Build.VERSION.SDK_INT >=

                    Build.VERSION_CODES.S

                ) {

                    MediaRecorder(context)

                } else {

                    @Suppress("DEPRECATION")

                    MediaRecorder()

                }

            recorder.apply {

                setAudioSource(

                    MediaRecorder.AudioSource.MIC

                )

                setOutputFormat(

                    MediaRecorder.OutputFormat.MPEG_4

                )

                setAudioEncoder(

                    MediaRecorder.AudioEncoder.AAC

                )

                setAudioEncodingBitRate(64000)

                setAudioSamplingRate(44100)

                setOutputFile(file.absolutePath)

                prepare()

                start()

            }

            audioRecorder = recorder

            audioFile = file

            recordingSeconds = 0

            isRecording = true

        } catch (e: Exception) {

            runCatching {

                recorder?.release()

            }

            audioRecorder = null

            audioFile = null

            isRecording = false

            file.delete()

            error = e.message

                ?: "Unable to start microphone"

        }

    }

    // =====================================

    // STOP OR CANCEL AUDIO RECORDING

    // =====================================

    fun stopAudioRecording(

        sendRecording: Boolean

    ) {

        val recorder = audioRecorder ?: return

        val file = audioFile

        var recordingValid = false

        try {

            recorder.stop()

            recordingValid =

                file != null &&

                        file.exists() &&

                        file.length() > 0

        } catch (e: Exception) {

            if (sendRecording) {

                error =

                    "Recording is too short or could not be saved."

            }

        } finally {

            runCatching {

                recorder.release()

            }

            audioRecorder = null

            audioFile = null

            isRecording = false

        }

        if (

            sendRecording &&

            recordingValid &&

            file != null

        ) {

            busy = true

            scope.launch {

                try {

                    val body = withContext(

                        Dispatchers.IO

                    ) {

                        require(

                            file.length() <=

                                    12L * 1024 * 1024

                        ) {

                            "Recording exceeds 12 MB"

                        }

                        Base64.encodeToString(

                            file.readBytes(),

                            Base64.NO_WRAP

                        )

                    }

                    withContext(Dispatchers.IO) {

                        StudySyncApi.sendMessage(

                            id,

                            token,

                            "AUDIO",

                            body

                        )

                    }

                    revision++

                } catch (e: CancellationException) {

                    throw e

                } catch (e: Exception) {

                    error = e.message

                        ?: "Audio upload failed"

                } finally {

                    busy = false

                    file.delete()

                }

            }

        } else {

            file?.delete()

        }

    }

    // =====================================

    // MICROPHONE PERMISSION

    // =====================================

    val microphonePermission =

        rememberLauncherForActivityResult(

            ActivityResultContracts.RequestPermission()

        ) { granted ->

            if (granted) {

                startAudioRecording()

            } else {

                error =

                    "Microphone permission is required to record audio."

            }

        }

    // =====================================

    // REAL-TIME SOCKET.IO CONNECTION

    // =====================================

    DisposableEffect(id, token) {

        val options = IO.Options.builder()

            .setAuth(mapOf("token" to token))

            .build()

        val socket = IO.socket(

            java.net.URI.create(

                "http://127.0.0.1:3000"

            ),

            options

        )

        socket.on(Socket.EVENT_CONNECT) {

            socket.emit("join_group", id)

            scope.launch {

                connected = true
                membersRevision++

                revision++

            }

        }

        socket.on(Socket.EVENT_DISCONNECT) {

            scope.launch {

                connected = false

            }

        }

        socket.on(Socket.EVENT_CONNECT_ERROR) {

            scope.launch {

                connected = false

            }

        }

        socket.on("messages_changed") {

            scope.launch {

                revision++

            }

        }

        socket.on("members_changed") {
            scope.launch { membersRevision++ }
        }
        socket.on("membership_revoked") { args ->
            if (args.firstOrNull()?.toString() == id.toString()) {
                scope.launch {
                    groupMembers = emptyList()
                    messages = emptyList()
                    if (isRecording) stopAudioRecording(false)
                    onBack()
                }
            }
        }
        socket.connect()

        onDispose {

            socket.off()

            socket.disconnect()

        }

    }

    // =====================================

    // LOAD CHAT HISTORY FROM POSTGRESQL

    // =====================================

    LaunchedEffect(id, token, membersRevision) {
        membersLoading = true
        membersError = null
        try {
            groupMembers = withContext(Dispatchers.IO) {
                StudySyncApi.getGroupMembers(id, token)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            groupMembers = emptyList()
            membersError = e.message ?: "Unable to load members"
        } finally {
            membersLoading = false
        }
    }

    LaunchedEffect(id, revision, token) {

        try {

            val data = withContext(Dispatchers.IO) {

                StudySyncApi.messages(

                    id,

                    token

                )

            }

            messages = (0 until data.length()).map {

                data.getJSONObject(it)

            }

        } catch (e: CancellationException) {

            throw e

        } catch (e: Exception) {

            error = e.message

                ?: "Failed to load messages"

        }

    }

    // Automatically scroll to latest message

    LaunchedEffect(messages.size) {

        if (messages.isNotEmpty()) {

            listState.animateScrollToItem(

                messages.lastIndex

            )

        }

    }

    // =====================================

    // AMBIENT LIGHT SENSOR

    // =====================================

    DisposableEffect(context) {

        val manager =

            context.getSystemService(

                Context.SENSOR_SERVICE

            ) as SensorManager

        val sensor = manager.getDefaultSensor(

            Sensor.TYPE_LIGHT

        )

        val listener = object : SensorEventListener {

            override fun onSensorChanged(

                event: SensorEvent

            ) {

                light = event.values[0]

            }

            override fun onAccuracyChanged(

                sensor: Sensor?,

                accuracy: Int

            ) {

            }

        }

        if (sensor != null) {

            manager.registerListener(

                listener,

                sensor,

                SensorManager.SENSOR_DELAY_NORMAL

            )

        }

        onDispose {

            manager.unregisterListener(listener)

        }

    }

    // =====================================

    // OPEN MEDIA MESSAGE

    // =====================================

    fun openMediaMessage(msg: JSONObject) {

        if (isRecording || busy) return

        busy = true

        scope.launch {

            try {

                val kind = msg.optString("kind")

                val extension =

                    if (kind == "AUDIO") {

                        "m4a"

                    } else {

                        "mp4"

                    }

                val file = withContext(

                    Dispatchers.IO

                ) {

                    File(

                        context.cacheDir,

                        "play-${UUID.randomUUID()}.$extension"

                    ).apply {

                        writeBytes(

                            Base64.decode(

                                msg.getString("body"),

                                Base64.DEFAULT

                            )

                        )

                    }

                }

                if (kind == "AUDIO") {

                    audioPlayback = file

                } else {

                    playback = file

                }

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                error = e.message

                    ?: "Media playback failed"

            } finally {

                busy = false

            }

        }

    }

    // =====================================

    // BACK NAVIGATION

    // =====================================

    fun leaveChat() {

        if (isRecording) {

            stopAudioRecording(false)

        }

        onBack()

    }

    BackHandler(enabled = true) {

        if (!busy) {

            leaveChat()

        }

    }

    // =====================================

    // MAIN CHAT INTERFACE

    // =====================================

    Scaffold(

        topBar = {

            TopAppBar(

                title = {

                    Column {

                        Text(

                            text = group.title

                        )

                        Text(

                            text = group.course,

                            style =

                                MaterialTheme.typography.bodySmall

                        )

                        Text(

                            text = if (connected) {

                                "Live chat connected"

                            } else {

                                "Live chat disconnected"

                            },

                            style =

                                MaterialTheme.typography.labelSmall,

                            color = if (connected) {

                                MaterialTheme.colorScheme.primary

                            } else {

                                MaterialTheme.colorScheme.error

                            }

                        )

                    }

                },

                actions = {
                    TextButton(enabled = !busy && !isRecording, onClick = {
                        showMembers = true
                        membersRevision++
                    }) {
                        Text(if (membersLoading || membersError != null) "Members"
                            else "Members (${groupMembers.size})")
                    }
                },
                navigationIcon = {

                    TextButton(

                        enabled = !busy,

                        onClick = {

                            leaveChat()

                        }

                    ) {

                        Text("Back")

                    }

                }

            )

        },

        bottomBar = {

            Column(

                modifier = Modifier

                    .navigationBarsPadding()

                    .imePadding()

                    .padding(8.dp),

                verticalArrangement =

                    Arrangement.spacedBy(8.dp)

            ) {

                // =====================================

                // RECORDING TIMER

                // =====================================

                if (isRecording) {

                    Card(

                        modifier = Modifier.fillMaxWidth(),

                        colors = CardDefaults.cardColors(

                            containerColor =

                                MaterialTheme.colorScheme.errorContainer

                        )

                    ) {

                        Row(

                            modifier = Modifier

                                .fillMaxWidth()

                                .padding(12.dp),

                            horizontalArrangement =

                                Arrangement.SpaceBetween,

                            verticalAlignment =

                                Alignment.CenterVertically

                        ) {

                            Column {

                                Text(

                                    text = "Recording audio...",

                                    color =

                                        MaterialTheme.colorScheme.error

                                )

                                Text(

                                    text = String.format(

                                        java.util.Locale.US,

                                        "%02d:%02d",

                                        recordingSeconds / 60,

                                        recordingSeconds % 60

                                    )

                                )

                            }

                            TextButton(

                                onClick = {

                                    stopAudioRecording(false)

                                }

                            ) {

                                Text("Cancel")

                            }

                        }

                    }

                }

                // =====================================

                // AUDIO AND VIDEO BUTTONS

                // =====================================

                Row(

                    modifier = Modifier.fillMaxWidth(),

                    horizontalArrangement =

                        Arrangement.spacedBy(8.dp)

                ) {

                    OutlinedButton(

                        modifier = Modifier.weight(1f),

                        enabled = !busy,

                        onClick = {

                            if (isRecording) {

                                stopAudioRecording(true)

                            } else {

                                val granted =

                                    ContextCompat.checkSelfPermission(

                                        context,

                                        Manifest.permission.RECORD_AUDIO

                                    ) ==

                                            PackageManager.PERMISSION_GRANTED

                                if (granted) {

                                    startAudioRecording()

                                } else {

                                    microphonePermission.launch(

                                        Manifest.permission.RECORD_AUDIO

                                    )

                                }

                            }

                        }

                    ) {

                        Text(

                            if (isRecording) {

                                "Stop & Send"

                            } else {

                                "Record audio"

                            }

                        )

                    }

                    OutlinedButton(

                        modifier = Modifier.weight(1f),

                        enabled =

                            !busy && !isRecording,

                        onClick = {

                            try {

                                recording.delete()

                                val uri =

                                    FileProvider.getUriForFile(

                                        context,

                                        "${context.packageName}.files",

                                        recording

                                    )

                                video.launch(uri)

                            } catch (e: Exception) {

                                error = e.message

                                    ?: "Unable to open camera"

                            }

                        }

                    ) {

                        Text("Record video")

                    }

                }

                // =====================================

                // UPLOAD PROGRESS

                // =====================================

                if (busy) {

                    LinearProgressIndicator(

                        modifier = Modifier.fillMaxWidth()

                    )

                }

                // =====================================

                // TEXT MESSAGE INPUT

                // =====================================

                Row(

                    horizontalArrangement =

                        Arrangement.spacedBy(8.dp),

                    verticalAlignment =

                        Alignment.CenterVertically

                ) {

                    OutlinedTextField(

                        value = draft,

                        onValueChange = {

                            draft = it

                        },

                        enabled =

                            !busy && !isRecording,

                        modifier =

                            Modifier.weight(1f),

                        placeholder = {

                            Text("Type a message...")

                        },

                        maxLines = 4

                    )

                    Button(

                        enabled =

                            !busy &&

                                    !isRecording &&

                                    draft.isNotBlank(),

                        onClick = {

                            send(

                                "TEXT",

                                draft.trim()

                            )

                        }

                    ) {

                        Text("Send")

                    }

                }

            }

        }

    ) { padding ->

        Column(

            modifier = Modifier

                .fillMaxSize()

                .padding(padding)

                .padding(12.dp)

        ) {

            // Ambient light sensor reading

            Text(

                text = light?.let {

                    if (it < 100) {

                        "Study environment: dim lighting"

                    } else {

                        "Study environment: ${it.toInt()} lux"

                    }

                } ?: "Light sensor unavailable",

                style =

                    MaterialTheme.typography.bodyMedium

            )

            Spacer(

                modifier = Modifier.height(8.dp)

            )

            // Empty chat state

            if (messages.isEmpty()) {

                Box(

                    modifier = Modifier

                        .weight(1f)

                        .fillMaxWidth(),

                    contentAlignment =

                        Alignment.Center

                ) {

                    Column(

                        horizontalAlignment =

                            Alignment.CenterHorizontally,

                        verticalArrangement =

                            Arrangement.spacedBy(8.dp)

                    ) {

                        Text(

                            text = "Welcome to ${group.title}",

                            style =

                                MaterialTheme.typography.titleLarge

                        )

                        Text(

                            "Start the conversation!"

                        )

                    }

                }

            } else {

                // =====================================

                // MESSAGE LIST

                // =====================================

                LazyColumn(

                    state = listState,

                    modifier = Modifier.weight(1f),

                    verticalArrangement =

                        Arrangement.spacedBy(8.dp)

                ) {

                    items(

                        items = messages,

                        key = {

                            it.getLong("id")

                        }

                    ) { msg ->

                        Card(

                            modifier =

                                Modifier.fillMaxWidth()

                        ) {

                            Column(

                                modifier =

                                    Modifier.padding(12.dp),

                                verticalArrangement =

                                    Arrangement.spacedBy(4.dp)

                            ) {

                                // Sender name

                                Text(

                                    text =

                                        msg.optString("sender"),

                                    style =

                                        MaterialTheme.typography.labelLarge

                                )

                                // Timestamp

                                Text(

                                    text =

                                        msg.optString("created_at"),

                                    style =

                                        MaterialTheme.typography.labelSmall

                                )

                                when (

                                    msg.optString("kind")

                                ) {

                                    "TEXT" -> {

                                        Text(

                                            msg.optString("body")

                                        )

                                    }

                                    "AUDIO" -> {

                                        Text(

                                            "Voice message"

                                        )

                                        Button(

                                            enabled =

                                                !busy && !isRecording,

                                            onClick = {

                                                openMediaMessage(msg)

                                            }

                                        ) {

                                            Text("Play audio")

                                        }

                                    }

                                    "VIDEO" -> {

                                        Text(

                                            "Video message"

                                        )

                                        Button(

                                            enabled =

                                                !busy && !isRecording,

                                            onClick = {

                                                openMediaMessage(msg)

                                            }

                                        ) {

                                            Text("Play video")

                                        }

                                    }

                                    else -> {

                                        Text(

                                            "Unsupported message"

                                        )

                                    }

                                }

                            }

                        }

                    }

                }

            }

        }

    }

    // =====================================

    // ERROR DIALOG

    // =====================================

    if (showMembers) {
        AlertDialog(
            onDismissRequest = { showMembers = false },
            title = { Column {
                Text("Group Members")
                Text(group.title, style = MaterialTheme.typography.bodyMedium)
                if (!membersLoading && membersError == null) {
                    Text("${groupMembers.size} participants", style = MaterialTheme.typography.bodySmall)
                }
            } },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        membersLoading -> CircularProgressIndicator()
                        membersError != null -> {
                            Text(membersError ?: "Unable to load members", color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = { membersRevision++ }) { Text("Try again") }
                        }
                        groupMembers.isEmpty() -> Text("No group members found.")
                        else -> LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 350.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(groupMembers, key = { it.id }) { member ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Surface(modifier = Modifier.size(48.dp), shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(member.initials, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(member.fullName + if (member.isMe) " (You)" else "",
                                            style = MaterialTheme.typography.titleMedium)
                                        Text("Group member", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMembers = false }) { Text("Close") } }
        )
    }

    error?.let { message ->

        AlertDialog(

            onDismissRequest = {

                error = null

            },

            title = {

                Text("Chat")

            },

            text = {

                Text(message)

            },

            confirmButton = {

                TextButton(

                    onClick = {

                        error = null

                    }

                ) {

                    Text("OK")

                }

            }

        )

    }

    // =====================================

    // AUDIO PLAYBACK DIALOG

    // =====================================

    audioPlayback?.let { file ->

        var playing by remember(file) {

            mutableStateOf(false)

        }

        var ready by remember(file) {

            mutableStateOf(false)

        }

        var completed by remember(file) {

            mutableStateOf(false)

        }

        val player = remember(file) {

            MediaPlayer()

        }

        DisposableEffect(file) {

            try {

                player.setDataSource(

                    file.absolutePath

                )

                player.setOnPreparedListener {

                    ready = true

                    it.start()

                    playing = true

                }

                player.setOnCompletionListener {

                    playing = false

                    completed = true

                }

                player.setOnErrorListener { _, _, _ ->

                    playing = false

                    ready = false

                    error = "Unable to play audio"

                    true

                }

                player.prepareAsync()

            } catch (e: Exception) {

                error = e.message

                    ?: "Audio playback failed"

            }

            onDispose {

                runCatching {

                    player.release()

                }

                file.delete()

            }

        }

        AlertDialog(

            onDismissRequest = {

                audioPlayback = null

            },

            title = {

                Text("Voice Message")

            },

            text = {

                Column(

                    verticalArrangement =

                        Arrangement.spacedBy(12.dp)

                ) {

                    Text(

                        when {

                            !ready ->

                                "Preparing audio..."

                            playing ->

                                "Playing voice message..."

                            completed ->

                                "Playback completed"

                            else ->

                                "Playback paused"

                        }

                    )

                    Button(

                        enabled = ready,

                        onClick = {

                            try {

                                if (playing) {

                                    player.pause()

                                    playing = false

                                } else {

                                    if (completed) {

                                        player.seekTo(0)

                                        completed = false

                                    }

                                    player.start()

                                    playing = true

                                }

                            } catch (e: Exception) {

                                error = e.message

                                    ?: "Playback failed"

                            }

                        }

                    ) {

                        Text(

                            if (playing) {

                                "Pause"

                            } else {

                                "Play"

                            }

                        )

                    }

                }

            },

            confirmButton = {

                TextButton(

                    onClick = {

                        audioPlayback = null

                    }

                ) {

                    Text("Close")

                }

            }

        )

    }

    // =====================================

    // VIDEO PLAYBACK DIALOG

    // =====================================

    playback?.let { file ->

        DisposableEffect(file) {

            onDispose {

                file.delete()

            }

        }

        AlertDialog(

            onDismissRequest = {

                playback = null

            },

            title = {

                Text("Video Message")

            },

            text = {

                AndroidView(

                    factory = { ctx ->

                        VideoView(ctx).apply {

                            setVideoPath(

                                file.absolutePath

                            )

                            val controller =

                                android.widget.MediaController(ctx)

                            controller.setAnchorView(this)

                            setMediaController(controller)

                            setOnPreparedListener {

                                start()

                            }

                            setOnErrorListener { _, _, _ ->

                                error =

                                    "Unable to play video"

                                true

                            }

                        }

                    },

                    modifier = Modifier

                        .fillMaxWidth()

                        .height(240.dp),

                    onRelease = {

                        it.stopPlayback()

                    }

                )

            },

            confirmButton = {

                TextButton(

                    onClick = {

                        playback = null

                    }

                ) {

                    Text("Close")

                }

            }

        )

    }

}
