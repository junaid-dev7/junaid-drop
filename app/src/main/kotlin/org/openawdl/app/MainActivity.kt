package org.openawdl.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.content.ContentValues
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.os.Environment
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import org.openawdl.bleadvertiser.AirDropAdvertiser
import java.io.File

/**
 * The whole UI: one launcher activity and plain programmatic Views (no
 * AndroidX, no services, no receivers). Every screen is functional; the
 * backend owns privilege and the only IPC is the child's pipes.
 */
class MainActivity : Activity() {
    private enum class Screen { WIFI, COMPAT, DISCOVERY, SEND, RECEIVE, PROGRESS, DIAGNOSTICS }

    private lateinit var client: BackendClient
    private val model = AppStateMachine()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var statusView: TextView
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private var screen = Screen.WIFI
    private var chosenFreq = BackendConfig.CHANNELS.first()
    private var advertiser: AirDropAdvertiser? = null
    private var shareAfterPermission = false
    private var receiveTree: Uri? = null
    private val wifiServer: WifiTransferServer? get() = WifiRuntime.server
    private val wifiLog: MutableList<String> get() = WifiRuntime.log
    private val wifiSharedDir by lazy { File(cacheDir, "wifi-shared").apply { mkdirs() } }

    private val prefs by lazy { getSharedPreferences("openawdl", MODE_PRIVATE) }
    private var hindi: Boolean = false
    private var lastWifiRender: Long = 0
    private fun t(en: String, hi: String) = if (hindi) hi else en

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receiveTree = prefs.getString(PREF_RECEIVE_TREE, null)?.let(Uri::parse)
        hindi = prefs.getString("lang", "en") == "hi"
        buildChrome()

        // Create the app-visible directories before the root backend does,
        // so they carry the app's SELinux label as well as its UID.
        File(filesDir, "send").mkdirs()
        File(filesDir, "receive").mkdirs()
        client = BackendClient(root = filesDir, listener = backendListener)
        if (!client.start()) {
            model.onBackendConnected(false)
            model.onCommandError("backend", "cannot start su -c ${BackendConfig.DEFAULT_BINARY}")
        } else {
            model.onBackendConnected(true)
        }
        render()
    }

    override fun onStop() {
        super.onStop()
        // No background work: leaving the UI ends sharing (BLE and AWDL).
        if (model.state.sharing || model.state.phase == SessionPhase.STARTING) {
            stopSharing()
        }
        WifiRuntime.listener = null
    }

    override fun onStart() {
        super.onStart()
        WifiRuntime.listener = {
            main.post {
                val now = System.currentTimeMillis()
                if (screen == Screen.WIFI && now - lastWifiRender > 600) {
                    lastWifiRender = now; render()
                }
            }
        }
        render()
    }

    override fun onDestroy() {
        advertiser?.shutdown()
        advertiser = null
        client.close()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_WIFI_FILES) {
            val uris = mutableListOf<Uri>()
            data?.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            data?.data?.let { if (uris.isEmpty()) uris.add(it) }
            uris.forEach { copyWifiShared(it) }
            if (uris.isNotEmpty()) startWifi()
            render()
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_SEND_FILE -> copySendFile(uri)
            REQ_RECEIVE_TREE -> {
                if (Saf.persistTree(this, uri)) {
                    receiveTree = uri
                    prefs.edit().putString(PREF_RECEIVE_TREE, uri.toString()).apply()
                    model.onUnsolicitedError("save folder: $uri")
                } else {
                    model.onUnsolicitedError("the folder grant could not be persisted")
                }
                render()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATIONS) { render(); return }
        if (requestCode != REQ_BLUETOOTH) return
        val granted = grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (!granted) {
            shareAfterPermission = false
            model.onCommandError("permission", "Bluetooth advertising permission was denied")
            render()
        } else if (shareAfterPermission) {
            shareAfterPermission = false
            startSharing()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun grad(colors: IntArray, radius: Float = 24f) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, colors).apply { cornerRadius = dp(radius.toInt()).toFloat() }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = grad(intArrayOf(Color.parseColor("#16294D"), Color.parseColor("#101E3A")), 22f)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(8), 0, dp(8)) }
        elevation = dp(4).toFloat()
    }

    private fun buildChrome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = grad(intArrayOf(Color.parseColor("#071228"), Color.parseColor("#0B2A5B"), Color.parseColor("#1B1050")), 0f)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(14), dp(6))
        }
        bar.addView(ImageView(this).apply {
            setImageResource(resources.getIdentifier("ic_launcher", "mipmap", packageName))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        titles.addView(TextView(this).apply { text = "Junaid Drop"; textSize = 24f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE) })
        titles.addView(TextView(this).apply { text = t("Fast Wi-Fi file transfer", "Tez Wi-Fi file transfer"); textSize = 13f; setTextColor(Color.parseColor("#9FB8E8")) })
        bar.addView(titles)
        bar.addView(Button(this).apply {
            text = if (hindi) "EN" else "हिंदी"; isAllCaps = false; setTextColor(Color.WHITE); textSize = 14f
            background = grad(intArrayOf(Color.parseColor("#2563EB"), Color.parseColor("#7C3AED")), 20f)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(42))
            setOnClickListener {
                hindi = !hindi
                prefs.edit().putString("lang", if (hindi) "hi" else "en").apply()
                buildChrome(); render()
            }
        })
        statusView = TextView(this).apply {
            textSize = 13f; setTextColor(Color.parseColor("#7DD3FC")); setPadding(dp(20), 0, dp(20), dp(4)); text = "● Ready"
        }
        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(14), dp(4), dp(14), dp(6)) }
        val navScroll = HorizontalScrollView(this).apply { addView(nav); isHorizontalScrollBarEnabled = false }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(28)) }
        val contentScroll = ScrollView(this).apply {
            addView(content)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(bar); root.addView(statusView); root.addView(navScroll); root.addView(contentScroll)
        setContentView(root)
        for (target in Screen.entries) {
            nav.addView(button(label(target)) { screen = target; render() }.apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { setMargins(dp(3), 0, dp(3), 0) }
                setPadding(dp(14), 0, dp(14), 0)
                background = if (target == screen) grad(intArrayOf(Color.parseColor("#0EA5E9"), Color.parseColor("#2563EB")), 20f)
                    else grad(intArrayOf(Color.parseColor("#1E335C"), Color.parseColor("#1E335C")), 20f)
            })
        }
    }

    private fun render() {
        statusView.text = "● " + if (wifiServer?.running == true) t("Transfer ON — link ready", "Transfer CHALU hai — link taiyaar hai") else t("Ready", "Taiyaar hai")
        content.removeAllViews()
        when (screen) {
            Screen.WIFI -> content.addView(wifiScreen())
            Screen.COMPAT -> content.addView(compatScreen())
            Screen.DISCOVERY -> content.addView(discoveryScreen())
            Screen.SEND -> content.addView(sendScreen())
            Screen.RECEIVE -> content.addView(receiveScreen())
            Screen.PROGRESS -> content.addView(progressScreen())
            Screen.DIAGNOSTICS -> content.addView(diagnosticsScreen())
        }
    }

    // ---- screens -----------------------------------------------------------

    private fun compatScreen(): View {
        val box = column()
        box.addView(heading("Device compatibility"))
        box.addView(
            paragraph(
                "Root and the patched OpenAWDL kernel are required: AWDL monitor TX " +
                    "uses kernel patch 0002. Sharing turns Android Wi-Fi off; the phone " +
                    "drops its Wi-Fi network for the session.",
            ),
        )
        val report = model.state.compat
        box.addView(
            paragraph(
                if (report.model.isEmpty()) {
                    "Not checked yet."
                } else {
                    "Model: ${report.model}\n" +
                        "Root: ${yes(report.root)}\n" +
                        "Kernel patch: ${yes(report.kernelPatch)}\n" +
                        "Bluetooth adapter: ${yes(report.bluetooth)}\n" +
                        if (report.kernelVersion.isNotEmpty()) "Kernel: ${report.kernelVersion}\n" else ""
                },
            ),
        )
        if (report.params.isNotEmpty()) {
            box.addView(heading("awdl_* module parameters"))
            report.params.forEach { (key, value) ->
                box.addView(paragraph("$key = ${value ?: "absent"}"))
            }
        }
        report.warnings.forEach { box.addView(paragraph("Warning: $it")) }
        box.addView(button("Run compatibility check") { runCompat() })
        box.addView(paragraph("Backend binary: ${BackendConfig.DEFAULT_BINARY}"))
        return box
    }

    private fun discoveryScreen(): View {
        val box = column()
        box.addView(heading("AirDrop discovery"))
        box.addView(
            paragraph(
                "Sharing is explicit. It starts the AirDrop BLE advertisement and the " +
                    "AWDL session, and stops both when you stop or leave this screen.",
            ),
        )
        val freqRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (freq in BackendConfig.CHANNELS) {
            freqRow.addView(
                button((if (freq == chosenFreq) "* " else "") + "$freq MHz") {
                    chosenFreq = freq
                    render()
                },
            )
        }
        box.addView(freqRow)
        box.addView(
            paragraph(
                when (model.state.phase) {
                    SessionPhase.SHARING -> "Sharing on ${model.state.freq ?: chosenFreq} MHz"
                    SessionPhase.STARTING -> "Starting..."
                    SessionPhase.STOPPING -> "Stopping..."
                    SessionPhase.STOPPED -> "Not sharing"
                },
            ),
        )
        box.addView(button(if (model.state.sharing) "Stop sharing" else "Start sharing") {
            if (model.state.sharing) stopSharing() else requestSharing()
        })
        box.addView(button("Browse for receivers") { browse() })
        if (model.state.peers.isEmpty()) {
            box.addView(paragraph("No receivers found yet."))
        } else {
            model.state.peers.forEach { peer ->
                box.addView(
                    paragraph(
                        "${peer.instance}\n${peer.addr ?: peer.host ?: "no address"}" +
                            (peer.port?.let { ":$it" } ?: ""),
                    ),
                )
            }
        }
        return box
    }

    private fun sendScreen(): View {
        val box = column()
        box.addView(heading("Send file"))
        box.addView(paragraph("The selected document is copied into the app's own send directory; the backend only receives its file id."))
        box.addView(button("Choose file") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, REQ_SEND_FILE)
        })
        box.addView(paragraph("Selected: ${model.state.sendFileName ?: "none"}"))
        box.addView(heading("Receiver"))
        if (model.state.peers.isEmpty()) {
            box.addView(paragraph("Browse on the discovery screen first."))
        } else {
            model.state.peers.forEach { peer ->
                box.addView(
                    button((if (peer == model.state.selectedPeer) "* " else "") + peer.instance) {
                        model.onPeerSelected(peer)
                        render()
                    },
                )
            }
        }
        val canSend = model.state.sendFileId != null && model.state.selectedPeer?.addr != null
        box.addView(button("Send") { sendSelected() }.apply { isEnabled = canSend })
        box.addView(
            paragraph(
                "Android-to-Mac AirDrop send is blocked in this phase: the Mac publishes " +
                    "no _airdrop._tcp listener on awdl0 until it hears an AirDrop BLE " +
                    "advertisement. The backend returns a clear send_not_available error.",
            ),
        )
        return box
    }

    private fun receiveScreen(): View {
        val box = column()
        box.addView(heading("Receive"))
        box.addView(
            paragraph(
                "Save folder: ${receiveTree ?: "not chosen (files stay staged in the app)"}",
            ),
        )
        box.addView(button("Choose save folder") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                )
            }
            startActivityForResult(intent, REQ_RECEIVE_TREE)
        })
        box.addView(paragraph("Receiving at: ${model.state.receiveAddr ?: "not started"}"))
        box.addView(button("Start receiving") { startReceiving() }.apply {
            isEnabled = model.state.sharing && model.state.receiveAddr == null
        })
        box.addView(button("Move staged files to the save folder") { moveStaged() })

        val pending = model.state.pending
        if (pending == null) {
            box.addView(heading("No request pending"))
        } else {
            box.addView(heading("Incoming request ${pending.id}"))
            box.addView(
                paragraph(
                    "From: ${pending.sender.ifEmpty { "unknown" }} (${pending.model})\n" +
                        "UNVERIFIED sender name (Everyone mode)\n" +
                        "Peer: ${pending.peer}\n" +
                        "Offered: ${pending.offered?.let { "$it bytes" } ?: "unknown"}\n" +
                        "/Ask sha256: ${pending.sha256}",
                ),
            )
            pending.files.forEach { file ->
                box.addView(
                    paragraph(
                        "- ${file.name} (${file.bytes?.let { "$it bytes" } ?: "size unknown"})" +
                            if (file.directory) " [directory]" else "",
                    ),
                )
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(button("Accept") { answer(pending.id, true) })
            row.addView(button("Decline") { answer(pending.id, false) })
            box.addView(row)
        }
        return box
    }

    private fun progressScreen(): View {
        val box = column()
        box.addView(heading("Transfers"))
        if (model.state.transfers.isEmpty()) {
            box.addView(paragraph("No transfers yet."))
        }
        model.state.transfers.sortedBy { it.id }.forEach { transfer ->
            box.addView(paragraph("Transfer ${transfer.id} (${transfer.phase})"))
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progress = ((transfer.fraction ?: 0.0) * 1000).toInt()
            }
            box.addView(bar)
            box.addView(
                paragraph(
                    "${transfer.received} / ${transfer.total ?: "?"} bytes" +
                        (transfer.error?.let { "\nError: $it" } ?: ""),
                ),
            )
            transfer.files.forEach { file ->
                box.addView(paragraph("- ${file.name} (${file.bytes} bytes) sha256 ${file.sha256}"))
            }
            if (transfer.phase == TransferPhase.RUNNING) {
                box.addView(button("Cancel transfer") { cancel(transfer.id) })
            }
        }
        return box
    }

    private fun diagnosticsScreen(): View {
        val box = column()
        box.addView(heading("Diagnostics"))
        box.addView(button("Refresh diagnostics") { refreshDiagnostics() })
        box.addView(button("Reconnect backend") { reconnect() })
        val diag = model.state.diagnostics
        box.addView(
            paragraph(
                "Backend: ${if (model.state.backendConnected) "connected" else "not connected"}\n" +
                    "Session: ${diag.state ?: model.state.phase.name.lowercase()}\n" +
                    "Uptime: ${diag.uptimeSecs} s\n" +
                    "Receiving: ${diag.receiving ?: "no"}\n" +
                    "Pending requests: ${diag.pendingRequests}",
            ),
        )
        if (diag.counters.isNotEmpty()) {
            box.addView(heading("Counters"))
            diag.counters.toSortedMap().forEach { (key, value) ->
                box.addView(paragraph("$key = $value"))
            }
        }
        box.addView(heading("Last errors"))
        val errors = (diag.lastErrors + model.state.errors).takeLast(30)
        if (errors.isEmpty()) {
            box.addView(paragraph("None."))
        } else {
            errors.forEach { box.addView(paragraph(it)) }
        }
        return box
    }

    // ---- commands ----------------------------------------------------------

    private fun runCompat() {
        client.command({ id -> Protocol.compatCheck(id) }) { reply ->
            if (reply.ok) {
                model.onCompat(Protocol.compatReport(reply.result))
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun requestSharing() {
        if (!hasBluetoothPermissions()) {
            shareAfterPermission = true
            val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
            } else {
                emptyArray()
            }
            if (permissions.isNotEmpty()) {
                requestPermissions(permissions, REQ_BLUETOOTH)
                return
            }
        }
        startSharing()
    }

    private fun startSharing() {
        model.onRequestStart(chosenFreq)
        render()
        beginBle()
        client.command({ id -> Protocol.sessionStart(id, chosenFreq) }) { reply ->
            if (reply.ok) {
                startReceiving()
            } else {
                stopBle()
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun stopSharing() {
        model.onRequestStop()
        render()
        stopBle()
        client.command({ id -> Protocol.sessionStop(id) }) { reply ->
            if (!reply.ok) model.onCommandError(reply.error, reply.detail)
            render()
        }
    }

    private fun startReceiving() {
        client.command({ id -> Protocol.receiveStart(id) }) { reply ->
            if (reply.ok) {
                val addr = reply.result?.get("addr")?.takeIf { !it.isJsonNull }?.asString
                model.onSession(
                    BackendEvent.State(
                        state = "receiving",
                        freq = null,
                        ifname = null,
                        reason = null,
                        addr = addr,
                    ),
                )
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun browse() {
        client.command({ id -> Protocol.browse(id) }) { reply ->
            if (reply.ok) {
                model.onPeers(Protocol.peers(reply.result))
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun sendSelected() {
        val fileId = model.state.sendFileId ?: return
        val peer = model.state.selectedPeer?.addr ?: return
        client.command({ id -> Protocol.send(id, peer, listOf(fileId)) }) { reply ->
            if (reply.ok) {
                model.onUnsolicitedError("send accepted")
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun answer(requestId: Long, accept: Boolean) {
        client.command({ id -> Protocol.answer(id, requestId, accept) }) { reply ->
            if (reply.ok) {
                model.onAnswered(requestId, accept)
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun cancel(transferId: Long) {
        client.command({ id -> Protocol.cancel(id, transferId) }) { reply ->
            if (reply.ok) {
                model.onCancelled(transferId)
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun refreshDiagnostics() {
        client.command({ id -> Protocol.diagnostics(id) }) { reply ->
            if (reply.ok) {
                model.onDiagnostics(Protocol.diagnostics(reply.result))
            } else {
                model.onCommandError(reply.error, reply.detail)
            }
            render()
        }
    }

    private fun reconnect() {
        client.close()
        model.onBackendConnected(false)
        val ok = client.start()
        model.onBackendConnected(ok)
        if (!ok) model.onCommandError("backend", "su -c ${BackendConfig.DEFAULT_BINARY} failed")
        render()
    }

    private fun copySendFile(uri: Uri) {
        model.onUnsolicitedError("copying the selected file...")
        render()
        Thread {
            val result = Saf.copyToOwnDirectory(this, uri, File(filesDir, "send"))
            main.post {
                if (result == null) {
                    model.onCommandError("file", "could not copy the selected document")
                } else {
                    model.onSendFile(result.second, result.first.name)
                }
                render()
            }
        }.start()
    }

    // ---- backend events ----------------------------------------------------

    private val backendListener = object : BackendClient.Listener {
        override fun onEvent(event: BackendEvent) {
            handleEvent(event)
        }

        override fun onExit(code: Int) {
            model.onBackendConnected(false)
            stopBle()
            model.onUnsolicitedError("backend exited with code $code")
            render()
        }

        override fun onStderr(line: String) {
            if (line.isBlank()) return
            model.onStderr(line)
            if (screen == Screen.DIAGNOSTICS) render()
        }
    }

    private fun handleEvent(event: BackendEvent) {
        when (event) {
            is BackendEvent.State -> {
                model.onSession(event)
                if (event.state == "stopped") stopBle()
                render()
            }
            is BackendEvent.Request -> {
                model.onRequest(event)
                screen = Screen.RECEIVE
                render()
            }
            is BackendEvent.Progress -> {
                model.onProgress(event.transferId, event.received, event.total)
                if (screen == Screen.PROGRESS) render()
            }
            is BackendEvent.Done -> {
                model.onDone(event.transferId, event.files)
                deliverReceived(event)
                render()
            }
            is BackendEvent.Error -> {
                if (event.transferId != null) {
                    model.onFailed(event.transferId, event.message)
                } else {
                    model.onUnsolicitedError(event.message)
                }
                render()
            }
            is BackendEvent.Discovered -> {
                model.onUnsolicitedError("discovered by ${event.sender} (${event.peer})")
                render()
            }
            is BackendEvent.File -> {
                // The done event carries the same list for the final screen.
            }
            is BackendEvent.Urls -> {
                model.onUnsolicitedError("sender offered ${event.urls.size} link(s); not opened")
                render()
            }
            is BackendEvent.Reply -> {
                // Unmatched replies are for a timed-out or unknown request.
            }
            is BackendEvent.Unknown -> {
                model.onUnsolicitedError("unknown backend event ${event.name}")
                render()
            }
        }
    }

    private fun moveStaged() {
        val staged = File(filesDir, "receive").listFiles()?.map { it.name }.orEmpty()
        if (staged.isEmpty()) {
            model.onUnsolicitedError("nothing staged to move")
            render()
            return
        }
        copyStaged(staged)
    }

    private fun deliverReceived(event: BackendEvent.Done) {
        copyStaged(event.paths)
    }

    private fun copyStaged(paths: List<String>) {
        val tree = receiveTree
        if (tree == null) {
            model.onUnsolicitedError("received ${paths.size} item(s); choose a save folder to move them")
            render()
            return
        }
        Thread {
            val failures = mutableListOf<String>()
            for (path in paths) {
                val source = File(File(filesDir, "receive"), path)
                if (!source.exists()) {
                    failures.add("$path is missing from the staging directory")
                    continue
                }
                try {
                    Saf.copyToTree(this, tree, source)
                    source.deleteRecursively()
                } catch (e: Exception) {
                    failures.add("${source.name}: ${e.message}")
                }
            }
            main.post {
                if (failures.isEmpty()) {
                    model.onUnsolicitedError("saved ${paths.size} item(s) to the chosen folder")
                } else {
                    failures.forEach(model::onUnsolicitedError)
                }
                render()
            }
        }.start()
    }

    // ---- BLE ---------------------------------------------------------------

    private fun beginBle() {
        stopBle()
        val adv = AirDropAdvertiser(this) { state, detail ->
            model.onUnsolicitedError("BLE ${state.name.lowercase()}: $detail")
            if (screen == Screen.DISCOVERY) render()
        }
        advertiser = adv
        if (!adv.start(BLE_SECONDS)) {
            model.onCommandError("ble", "AirDrop BLE advertising did not start: ${adv.reason}")
        }
    }

    private fun stopBle() {
        advertiser?.let { adv ->
            adv.stop("sharing stopped")
            adv.shutdown()
        }
        advertiser = null
    }

    private fun hasBluetoothPermissions(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    // ---- small view helpers ------------------------------------------------

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text; textSize = 18f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE); setPadding(0, dp(6), 0, dp(6))
    }


    private fun bigCircle(label: String, sub: String, colors: IntArray, onClick: () -> Unit): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Button(this).apply {
            text = label; textSize = 34f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); isAllCaps = false
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { shape = GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(128), dp(128))
            elevation = dp(8).toFloat()
            setOnClickListener { try { onClick() } catch (e: Exception) { Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_SHORT).show() } }
        })
        col.addView(TextView(this).apply { text = sub; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        return col
    }

    private fun wifiScreen(): View {
        val box = column()
        val hero = card()
        hero.addView(TextView(this).apply {
            text = t("Send & receive files — no cable, no internet", "फाइलें भेजें और पाएं — बिना केबल, बिना इंटरनेट")
            textSize = 16f; setTextColor(Color.parseColor("#DCE9FF")); gravity = Gravity.CENTER
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(18), 0, dp(6)) }
        row.addView(bigCircle("↑", "SEND", intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#2563EB"))) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivityForResult(intent, REQ_WIFI_FILES)
        })
        row.addView(bigCircle("↓", "RECEIVE", intArrayOf(Color.parseColor("#34D399"), Color.parseColor("#0891B2"))) { startWifi() })
        hero.addView(row)
        hero.addView(TextView(this).apply {
            text = t("Keep both phones on the same Wi-Fi / hotspot", "दोनों फोन एक ही Wi-Fi / hotspot पर रखें")
            textSize = 13f; setTextColor(Color.parseColor("#9FB8E8")); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
        })
        box.addView(hero)

        val server = wifiServer
        val linkCard = card()
        if (server == null || !server.running) {
            linkCard.addView(heading(t("Start transfer", "ट्रांसफर शुरू करें")))
            linkCard.addView(paragraph(t(
                "Tap RECEIVE, then open the link in iPhone Safari. For SEND, choose files first.",
                "RECEIVE दबाएं, फिर लिंक iPhone के Safari में खोलें। SEND के लिए पहले फाइलें चुनें।")))
            linkCard.addView(button("▶  Start Wi-Fi Transfer") { startWifi() })
        } else {
            linkCard.addView(heading(t("● Link ready — open in iPhone Safari", "● लिंक तैयार है — iPhone Safari में खोलें")))
            val urls = server.urls()
            if (urls.isEmpty()) linkCard.addView(paragraph(t(
                "No Wi-Fi IP found — turn on Wi-Fi/hotspot and restart.",
                "Wi-Fi IP नहीं मिला — Wi-Fi/hotspot चालू करके फिर शुरू करें।")))
            urls.forEach { u ->
                linkCard.addView(TextView(this).apply {
                    text = u; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#7DD3FC")); setTextIsSelectable(true); setPadding(0, dp(6), 0, dp(6))
                })
            }
            linkCard.addView(button("⏹  Stop Transfer") { TransferService.stop(this); main.postDelayed({ render() }, 300) })
        }
        box.addView(linkCard)

        // progress
        val pct = wifiLog.lastOrNull { it.contains("%") }?.let { Regex("(\\d+)%").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (pct != null && pct in 1..99) {
            val pc = card()
            pc.addView(heading(t("Transferring… $pct%", "ट्रांसफर हो रहा है… $pct%")))
            pc.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = pct })
            wifiLog.lastOrNull { it.contains("%") }?.let { pc.addView(paragraph(it)) }
            box.addView(pc)
        }

        val shared = wifiSharedDir.listFiles()?.filter { it.isFile } ?: emptyList()
        val sendCard = card()
        sendCard.addView(heading(t("📤 Files to send to iPhone", "📤 iPhone को भेजने वाली फाइलें")))
        if (shared.isEmpty()) sendCard.addView(paragraph(t("No files chosen yet.", "अभी कोई फाइल नहीं चुनी।")))
        shared.forEach { f -> sendCard.addView(paragraph("• ${f.name}  (${WifiTransferServer.human(f.length())})")) }
        sendCard.addView(button("📁 Choose Files") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivityForResult(intent, REQ_WIFI_FILES)
        })
        if (shared.isNotEmpty()) sendCard.addView(button("Clear") { shared.forEach { it.delete() }; render() })
        box.addView(sendCard)

        val recvCard = card()
        recvCard.addView(heading(t("📥 Received files", "📥 आई हुई फाइलें")))
        val received = wifiLog.filter { it.startsWith("Received") }
        if (received.isEmpty()) recvCard.addView(paragraph(t(
            "Nothing received yet. Files save to Downloads/JunaidDrop.",
            "अभी कुछ नहीं आया। फाइलें Downloads/JunaidDrop में सेव होंगी।")))
        received.takeLast(10).reversed().forEach { recvCard.addView(paragraph("✓ " + it.removePrefix("Received "))) }
        box.addView(recvCard)

        val statusCard = card()
        statusCard.addView(heading(t("Status", "स्थिति")))
        if (wifiLog.isEmpty()) statusCard.addView(paragraph("—"))
        wifiLog.takeLast(8).forEach { statusCard.addView(paragraph(it)) }
        box.addView(statusCard)
        return box
    }

    private fun startWifi() {
        // v0.5: server lives in a foreground service, so transfer keeps
        // running when the app goes to background / screen off.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        TransferService.start(this)
        main.postDelayed({ render() }, 400)
        render()
    }

    private fun copyWifiShared(uri: Uri) {
        try {
            var name = "file-${System.currentTimeMillis()}"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) c.getString(i)?.let { name = it }
                }
            }
            val dest = File(wifiSharedDir, name.replace("/", "_"))
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it, 64 * 1024) }
            }
            wifiLog.add("Shared: $name")
        } catch (e: Exception) {
            wifiLog.add("Share failed: ${e.message}")
        }
    }

    /** Save an uploaded temp file into Downloads/JunaidDrop via MediaStore. */
    private fun saveToDownloads(temp: File, name: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, WifiTransferServer.mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/JunaidDrop")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Downloads mein save nahi hua")
        contentResolver.openOutputStream(uri)?.use { out ->
            temp.inputStream().buffered(256 * 1024).use { it.copyTo(out, 256 * 1024) }
        } ?: throw IllegalStateException("Downloads stream nahi khula")
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        temp.delete()
        return "Downloads/JunaidDrop/$name"
    }

    private fun paragraph(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; setTextColor(Color.parseColor("#C7D7F5"))
        setPadding(0, dp(4), 0, dp(4)); setTextIsSelectable(true)
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; setTextColor(Color.WHITE); textSize = 15f
        background = grad(intArrayOf(Color.parseColor("#0EA5E9"), Color.parseColor("#2563EB")), 18f)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { setMargins(0, dp(6), 0, dp(6)) }
        setOnClickListener {
            try {
                onClick()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun yes(value: Boolean) = if (value) "yes" else "NO"

    private fun label(target: Screen) = when (target) {
        Screen.WIFI -> t("Home", "Ghar")
        Screen.COMPAT -> t("Check", "Jaanch")
        Screen.DISCOVERY -> t("AirDrop", "AirDrop")
        Screen.SEND -> "Send"
        Screen.RECEIVE -> "Receive"
        Screen.PROGRESS -> t("Progress", "Pragati")
        Screen.DIAGNOSTICS -> t("Info", "Jaankari")
    }

    companion object {
        private const val REQ_SEND_FILE = 1001
        private const val REQ_RECEIVE_TREE = 1002
        private const val REQ_BLUETOOTH = 1003
        private const val REQ_WIFI_FILES = 1004
        private const val REQ_NOTIFICATIONS = 1005
        private const val BLE_SECONDS = 3600
        private const val PREF_RECEIVE_TREE = "receive_tree"
    }
}
