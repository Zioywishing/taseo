package com.miaospring.taseo

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.StatFs
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Native Android Environment Manager UI for Taseo v0.4.
 * Runs in the Android host shell so users can ALWAYS create, start, stop, rescue, configure,
 * or delete Linux environments even when the primary Linux rootfs/daemon cannot boot.
 */
class EnvManagerController(
    private val activity: AppCompatActivity,
    private val onRequestAllFilesPermission: (onResult: (Boolean) -> Unit) -> Unit,
    private val onEnterEnv: (envId: String) -> Unit,
    private val onStartEnv: (envId: String, makePrimary: Boolean) -> Unit,
    private val onRestartEnv: (envId: String) -> Unit,
    private val onStopEnv: (envId: String) -> Unit,
    private val onResetEnv: (envId: String) -> Unit
) {
    private var managerDialog: Dialog? = null
    private var observerJob: Job? = null

    fun isShowing(): Boolean = managerDialog?.isShowing == true

    fun dismiss() {
        observerJob?.cancel()
        observerJob = null
        managerDialog?.dismiss()
        managerDialog = null
    }

    fun show(focusConfigEnvId: String? = null) {
        if (managerDialog?.isShowing == true) {
            if (focusConfigEnvId != null) {
                EnvironmentStore.getEnv(activity, focusConfigEnvId)?.let { showEnvConfigDialog(it) }
            }
            return
        }

        val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070709"))
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#0D0F12"))
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(activity).apply {
            text = activity.getString(R.string.env_mgr_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitleTv = TextView(activity).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(titleTv)
        titleCol.addView(subtitleTv)

        val closeBtn = createPillButton(
            text = activity.getString(R.string.btn_close),
            bgHex = "#1E222A",
            fgHex = "#E5E7EB"
        ) {
            dialog.dismiss()
        }
        topBar.addView(titleCol)
        topBar.addView(closeBtn)
        root.addView(topBar)

        // Divider
        root.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#1F242D"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        // Scrollable Body
        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val contentCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }
        scroll.addView(contentCol)
        root.addView(scroll)

        // Bottom Create Button Bar
        val bottomBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
            setBackgroundColor(Color.parseColor("#0D0F12"))
        }
        val createBtn = createPillButton(
            text = "+ " + activity.getString(R.string.btn_create_env),
            bgHex = "#F59E0B",
            fgHex = "#0B0C0E",
            bold = true
        ) {
            showCreateEnvDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            )
        }
        bottomBar.addView(createBtn)
        root.addView(bottomBar)

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            observerJob?.cancel()
            observerJob = null
            if (managerDialog === dialog) managerDialog = null
        }

        managerDialog = dialog
        dialog.show()

        // Observe live store + running map + bootstrap states
        EnvironmentStore.ensureLoaded(activity)
        observerJob = activity.lifecycleScope.launch {
            combine(
                EnvironmentStore.snapshot,
                DaemonService.runningEnvs,
                BootstrapManager.states
            ) { snap, running, boots ->
                Triple(snap, running, boots)
            }.collect { (snap, running, boots) ->
                if (snap == null) return@collect
                val freeGb = formatFreeDiskSpace(activity)
                subtitleTv.text = activity.getString(
                    R.string.env_mgr_subtitle,
                    running.size,
                    snap.policy.maxConcurrentEnvs,
                    freeGb
                )
                renderManagerContent(contentCol, snap, running, boots)
            }
        }

        if (focusConfigEnvId != null) {
            EnvironmentStore.getEnv(activity, focusConfigEnvId)?.let {
                contentCol.post { showEnvConfigDialog(it) }
            }
        }
    }

    private fun renderManagerContent(
        container: LinearLayout,
        snap: EnvRegistrySnapshot,
        running: Map<String, RunningEnvInstance>,
        boots: Map<String, BootstrapState>
    ) {
        container.removeAllViews()

        // Policy Card (Concurrency cap + Idle Auto-Reclaim)
        val policyCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox("#12151B", "#232833", 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        policyCard.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_policy_section)
            setTextColor(Color.parseColor("#D1D5DB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        })

        // Max Concurrent Envs Row
        val concRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        concRow.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_policy_concurrency)
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val concChips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(1, 2, 3).forEach { cap ->
            val selected = snap.policy.maxConcurrentEnvs == cap
            val label = if (cap == 3) {
                activity.getString(R.string.env_policy_concurrency_exp, cap)
            } else {
                activity.getString(R.string.env_policy_concurrency_val, cap)
            }
            concChips.addView(
                createChip(label, selected) {
                    EnvironmentStore.updatePolicy(activity, snap.policy.copy(maxConcurrentEnvs = cap))
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                }
            )
        }
        concRow.addView(concChips)
        policyCard.addView(concRow)

        // Idle Reclaim Row
        val idleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        idleRow.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_policy_idle)
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val idleChips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(0, 15, 30).forEach { mins ->
            val selected = (mins == 0 && snap.policy.idleReclaimMinutes == 0) ||
                (mins == 15 && snap.policy.idleReclaimMinutes in 1..20) ||
                (mins == 30 && snap.policy.idleReclaimMinutes > 20)
            val label = if (mins == 0) {
                activity.getString(R.string.env_policy_idle_off)
            } else {
                activity.getString(R.string.env_policy_idle_mins, mins)
            }
            idleChips.addView(
                createChip(label, selected) {
                    EnvironmentStore.updatePolicy(activity, snap.policy.copy(idleReclaimMinutes = mins))
                    DaemonService.notifyPolicyChanged()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                }
            )
        }
        idleRow.addView(idleChips)
        policyCard.addView(idleRow)
        container.addView(policyCard)

        // Environment Cards
        val runningIds = running.keys
        for (env in snap.envs) {
            val inst = running[env.id]
            val boot = boots[env.id]
            val isPrimary = env.id == snap.primaryEnvId
            val isRunning = inst != null && inst.process.isAlive
            val isBooting = boot?.isRunning == true
            val rescuer = EnvironmentStore.findRescuerOf(activity, env.id, runningIds)
            val distro = DistroCatalog.find(env.distroId)

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBox(
                    fillHex = "#12151B",
                    strokeHex = if (isPrimary) "#F59E0B" else "#232833",
                    radiusDp = 12,
                    strokeWidthDp = if (isPrimary) 1.5f else 1f
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }

            // Header Row: Distro Badge + Env Name + Status Pill
            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val distroDot = TextView(activity).apply {
                text = distro.shortName.take(2).uppercase(Locale.US)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = roundedBox(distro.badgeColorHex, distro.badgeColorHex, 8)
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
            }
            val nameCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            nameCol.addView(TextView(activity).apply {
                text = env.name
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val sizeLabel = if (env.cachedSizeMb > 0L) {
                formatStorageMb(env.cachedSizeMb)
            } else {
                activity.getString(R.string.env_size_unknown)
            }
            val portSuffix = if (isRunning) " · :${inst!!.port}" else ""
            nameCol.addView(TextView(activity).apply {
                text = "${distro.displayName} · $sizeLabel$portSuffix"
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })

            val (statusText, statusColor) = when {
                isRunning && isPrimary -> activity.getString(R.string.env_status_primary_running) to "#10B981"
                isRunning -> activity.getString(R.string.env_status_bg_running) to "#38BDF8"
                isBooting -> activity.getString(R.string.env_status_starting, boot?.progressPercent ?: 0) to "#F59E0B"
                rescuer != null -> activity.getString(R.string.env_status_locked_by, rescuer.name) to "#F97316"
                boot?.errorMessage != null -> activity.getString(R.string.env_status_error) to "#EF4444"
                else -> activity.getString(R.string.env_status_stopped) to "#6B7280"
            }
            val statusBadge = TextView(activity).apply {
                text = statusText
                setTextColor(Color.parseColor(statusColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = roundedBox("#1B1F27", statusColor, 99)
            }
            headerRow.addView(distroDot)
            headerRow.addView(nameCol)
            headerRow.addView(statusBadge)
            card.addView(headerRow)

            // Safety Badges (Host Storage Mount / Rescue Mount)
            val badges = mutableListOf<Pair<String, String>>()
            if (env.hostStorageMode == HostStorageMode.SCOPED) {
                badges.add(activity.getString(R.string.env_badge_storage_scoped) to "#F59E0B")
            } else if (env.hostStorageMode == HostStorageMode.FULL) {
                badges.add(activity.getString(R.string.env_badge_storage_full) to "#EF4444")
            }
            if (env.rescueTargetEnvId != null) {
                val targetName = snap.envs.firstOrNull { it.id == env.rescueTargetEnvId }?.name ?: env.rescueTargetEnvId
                badges.add(activity.getString(R.string.env_badge_rescue, targetName) to "#38BDF8")
            }
            if (badges.isNotEmpty()) {
                val badgeRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                badges.forEach { (text, hex) ->
                    badgeRow.addView(TextView(activity).apply {
                        this.text = text
                        setTextColor(Color.parseColor(hex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        background = roundedBox("#181C24", hex, 8)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                    })
                }
                card.addView(badgeRow)
            }

            // Live Bootstrap Progress Bar if booting or errored
            if (isBooting) {
                val activeBoot = boot!!
                card.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = activeBoot.progressPercent
                    progressTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                    progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#232833"))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(6)
                    ).apply { topMargin = dp(10) }
                })
                card.addView(TextView(activity).apply {
                    text = "${activeBoot.title} · ${activeBoot.detail}"
                    setTextColor(Color.parseColor("#D1D5DB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 2
                    setPadding(0, dp(4), 0, 0)
                })
            } else if (!isRunning && boot?.errorMessage != null) {
                card.addView(TextView(activity).apply {
                    text = boot.errorMessage
                    setTextColor(Color.parseColor("#FCA5A5"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 3
                    setPadding(0, dp(8), 0, 0)
                })
            }

            // Action Buttons Row
            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }

            if (isRunning) {
                actionRow.addView(
                    createPillButton(
                        text = activity.getString(R.string.btn_enter),
                        bgHex = "#F59E0B",
                        fgHex = "#0B0C0E",
                        bold = true
                    ) {
                        managerDialog?.dismiss()
                        onEnterEnv(env.id)
                    }.apply { marginEndDp(6) }
                )
                actionRow.addView(
                    createPillButton(
                        text = activity.getString(R.string.btn_stop),
                        bgHex = "#232833",
                        fgHex = "#F87171"
                    ) {
                        onStopEnv(env.id)
                    }.apply { marginEndDp(6) }
                )
            } else if (!isBooting) {
                val startDisabled = rescuer != null
                actionRow.addView(
                    createPillButton(
                        text = activity.getString(R.string.btn_start_env),
                        bgHex = if (startDisabled) "#1C1F26" else "#10B981",
                        fgHex = if (startDisabled) "#6B7280" else "#07130E",
                        bold = !startDisabled,
                        enabled = !startDisabled
                    ) {
                        onStartEnv(env.id, false)
                    }.apply { marginEndDp(6) }
                )
            }

            actionRow.addView(
                createPillButton(
                    text = activity.getString(R.string.btn_configure),
                    bgHex = "#1E222A",
                    fgHex = "#E5E7EB"
                ) {
                    showEnvConfigDialog(env)
                }.apply { marginEndDp(6) }
            )

            if (!isRunning && !isBooting && snap.envs.size > 1 && rescuer == null) {
                actionRow.addView(
                    createPillButton(
                        text = activity.getString(R.string.btn_delete),
                        bgHex = "#2A1519",
                        fgHex = "#F87171"
                    ) {
                        confirmDeleteEnv(env)
                    }
                )
            } else if (!isRunning && !isBooting && boot?.errorMessage != null && rescuer == null) {
                actionRow.addView(
                    createPillButton(
                        text = activity.getString(R.string.btn_reset_env),
                        bgHex = "#2A1519",
                        fgHex = "#F87171"
                    ) {
                        confirmResetEnv(env)
                    }
                )
            }

            card.addView(actionRow)
            container.addView(card)
        }
    }

    private fun showCreateEnvDialog() {
        var selectedDistro = DistroCatalog.ALL.first()
        var selectedStorage = HostStorageMode.OFF
        var selectedRescueId: String? = null

        val snap = EnvironmentStore.ensureLoaded(activity)
        val runningIds = DaemonService.runningEnvs.value.keys
        val stoppedCandidates = snap.envs.filter {
            it.id !in runningIds && EnvironmentStore.findRescuerOf(activity, it.id, runningIds) == null
        }

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        scroll.addView(col)

        // Free space hint
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_create_space_hint, formatFreeDiskSpace(activity))
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(10))
        })

        // Name Input
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_create_name_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        })
        val nameEdit = EditText(activity).apply {
            hint = activity.getString(R.string.env_create_name_hint)
            setText(selectedDistro.shortName)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6B7280"))
            setSingleLine(true)
        }
        col.addView(nameEdit)

        // Distro Picker (10 curated glibc distros)
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_create_distro_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(12), 0, dp(6))
        })

        val distroGroup = RadioGroup(activity)
        val distroIdMap = mutableMapOf<Int, DistroSpec>()
        DistroCatalog.ALL.forEachIndexed { idx, spec ->
            val recTag = if (spec.recommended) " ★" else ""
            val rb = RadioButton(activity).apply {
                id = View.generateViewId()
                text = "${spec.displayName}$recTag  [${spec.family.label} · ~${spec.approxDownloadMb}MB]"
                setTextColor(Color.parseColor("#E5E7EB"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                buttonTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            distroIdMap[rb.id] = spec
            distroGroup.addView(rb)
            if (idx == 0) distroGroup.check(rb.id)
        }
        distroGroup.setOnCheckedChangeListener { _, checkedId ->
            val prevName = selectedDistro.shortName
            val next = distroIdMap[checkedId] ?: return@setOnCheckedChangeListener
            selectedDistro = next
            val curText = nameEdit.text.toString().trim()
            if (curText.isEmpty() || curText == prevName) {
                nameEdit.setText(next.shortName)
            }
        }
        col.addView(distroGroup)

        // Optional Host Storage Mount
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_config_storage_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(4))
        })
        val storageSummaryTv = TextView(activity).apply {
            text = storageModeLabel(selectedStorage)
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val storageBtnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        fun refreshStorageButtons() {
            storageSummaryTv.text = storageModeLabel(selectedStorage)
            storageBtnRow.removeAllViews()
            listOf(HostStorageMode.OFF, HostStorageMode.SCOPED, HostStorageMode.FULL).forEach { mode ->
                storageBtnRow.addView(
                    createChip(storageModeShort(mode), selectedStorage == mode) {
                        if (mode == HostStorageMode.OFF) {
                            selectedStorage = HostStorageMode.OFF
                            refreshStorageButtons()
                        } else {
                            confirmHostStorageRisk(mode) { granted ->
                                if (granted) {
                                    selectedStorage = mode
                                    refreshStorageButtons()
                                }
                            }
                        }
                    }.apply { marginEndDp(6) }
                )
            }
        }
        refreshStorageButtons()
        col.addView(storageBtnRow)
        col.addView(storageSummaryTv)

        // Optional Rescue Mount (only stopped targets)
        if (stoppedCandidates.isNotEmpty()) {
            col.addView(TextView(activity).apply {
                text = activity.getString(R.string.env_config_rescue_label)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(14), 0, dp(4))
            })
            val rescueGroup = RadioGroup(activity)
            val noneRb = RadioButton(activity).apply {
                id = View.generateViewId()
                text = activity.getString(R.string.env_config_rescue_none)
                setTextColor(Color.parseColor("#E5E7EB"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                buttonTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            }
            rescueGroup.addView(noneRb)
            rescueGroup.check(noneRb.id)
            val rescueMap = mutableMapOf<Int, String?>(noneRb.id to null)
            stoppedCandidates.forEach { target ->
                val rb = RadioButton(activity).apply {
                    id = View.generateViewId()
                    text = "${target.name}  (/mnt/taseo-envs/${target.id})"
                    setTextColor(Color.parseColor("#E5E7EB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    buttonTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                }
                rescueMap[rb.id] = target.id
                rescueGroup.addView(rb)
            }
            rescueGroup.setOnCheckedChangeListener { _, checkedId ->
                selectedRescueId = rescueMap[checkedId]
            }
            col.addView(rescueGroup)
        }

        // Make primary checkbox
        val makePrimaryCb = CheckBox(activity).apply {
            text = activity.getString(R.string.env_create_set_primary)
            isChecked = false
            setTextColor(Color.parseColor("#E5E7EB"))
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
            setPadding(0, dp(12), 0, 0)
        }
        col.addView(makePrimaryCb)

        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.env_create_title))
            .setView(scroll)
            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
            .setPositiveButton(activity.getString(R.string.btn_create_and_start)) { _, _ ->
                val created = EnvironmentStore.createEnv(
                    context = activity,
                    name = nameEdit.text.toString().trim().ifEmpty { selectedDistro.shortName },
                    distroId = selectedDistro.id,
                    hostStorageMode = selectedStorage,
                    rescueTargetEnvId = selectedRescueId
                )
                Toast.makeText(
                    activity,
                    activity.getString(R.string.toast_env_created, created.name),
                    Toast.LENGTH_SHORT
                ).show()
                if (makePrimaryCb.isChecked) {
                    managerDialog?.dismiss()
                }
                onStartEnv(created.id, makePrimaryCb.isChecked)
            }
            .show()
    }

    fun showEnvConfigDialog(initialEnv: EnvRecord) {
        val env = EnvironmentStore.getEnv(activity, initialEnv.id) ?: return
        val snap = EnvironmentStore.ensureLoaded(activity)
        val runningIds = DaemonService.runningEnvs.value.keys
        val isRunning = env.id in runningIds

        var selectedStorage = env.hostStorageMode
        var selectedRescueId = env.rescueTargetEnvId

        val stoppedCandidates = snap.envs.filter {
            it.id != env.id &&
                it.id !in runningIds &&
                (EnvironmentStore.findRescuerOf(activity, it.id, runningIds)?.id in setOf(null, env.id))
        }

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        scroll.addView(col)

        // Rename
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_config_name_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        })
        val nameEdit = EditText(activity).apply {
            setText(env.name)
            setTextColor(Color.WHITE)
            setSingleLine(true)
        }
        col.addView(nameEdit)

        // Host Storage Mount
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_config_storage_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(4))
        })
        val storageDescTv = TextView(activity).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val storageBtnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        fun refreshStorageChips() {
            storageDescTv.text = storageModeLabel(selectedStorage)
            storageBtnRow.removeAllViews()
            listOf(HostStorageMode.OFF, HostStorageMode.SCOPED, HostStorageMode.FULL).forEach { mode ->
                storageBtnRow.addView(
                    createChip(storageModeShort(mode), selectedStorage == mode) {
                        if (mode == HostStorageMode.OFF || mode == env.hostStorageMode && EnvironmentStore.hasAllFilesAccess()) {
                            selectedStorage = mode
                            refreshStorageChips()
                        } else {
                            confirmHostStorageRisk(mode) { granted ->
                                if (granted) {
                                    selectedStorage = mode
                                    refreshStorageChips()
                                }
                            }
                        }
                    }.apply { marginEndDp(6) }
                )
            }
        }
        refreshStorageChips()
        col.addView(storageBtnRow)
        col.addView(storageDescTv)

        if (isRunning) {
            col.addView(TextView(activity).apply {
                text = activity.getString(R.string.env_config_storage_restart_hint)
                setTextColor(Color.parseColor("#F59E0B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(4), 0, 0)
            })
        }

        // Single-Target Rescue Mount
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_config_rescue_label)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(4))
        })
        col.addView(TextView(activity).apply {
            text = activity.getString(R.string.env_config_rescue_hint)
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 0, 0, dp(6))
        })

        if (stoppedCandidates.isEmpty() && selectedRescueId == null) {
            col.addView(TextView(activity).apply {
                text = activity.getString(R.string.env_config_rescue_no_stopped)
                setTextColor(Color.parseColor("#6B7280"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        } else {
            val rescueGroup = RadioGroup(activity)
            val noneRb = RadioButton(activity).apply {
                id = View.generateViewId()
                text = activity.getString(R.string.env_config_rescue_none)
                setTextColor(Color.parseColor("#E5E7EB"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                buttonTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            }
            rescueGroup.addView(noneRb)
            val rescueMap = mutableMapOf<Int, String?>(noneRb.id to null)
            var checkedRbId = noneRb.id
            stoppedCandidates.forEach { target ->
                val rb = RadioButton(activity).apply {
                    id = View.generateViewId()
                    text = "${target.name}  (/mnt/taseo-envs/${target.id})"
                    setTextColor(Color.parseColor("#E5E7EB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    buttonTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                }
                rescueMap[rb.id] = target.id
                rescueGroup.addView(rb)
                if (target.id == selectedRescueId) checkedRbId = rb.id
            }
            rescueGroup.check(checkedRbId)
            rescueGroup.setOnCheckedChangeListener { _, checkedId ->
                selectedRescueId = rescueMap[checkedId]
            }
            col.addView(rescueGroup)
        }

        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.env_config_title, env.name))
            .setView(scroll)
            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
            .setPositiveButton(activity.getString(R.string.btn_save)) { _, _ ->
                val mountChanged = selectedStorage != env.hostStorageMode || selectedRescueId != env.rescueTargetEnvId
                val nextName = nameEdit.text.toString().trim().ifEmpty { env.name }.take(40)
                EnvironmentStore.updateEnv(activity, env.id) {
                    it.copy(
                        name = nextName,
                        hostStorageMode = selectedStorage,
                        rescueTargetEnvId = selectedRescueId
                    )
                }
                Toast.makeText(activity, activity.getString(R.string.toast_env_updated), Toast.LENGTH_SHORT).show()
                if (isRunning && mountChanged) {
                    promptRestartForMount(env.id)
                }
            }
            .show()
    }

    private fun promptRestartForMount(envId: String) {
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.env_restart_prompt_title))
            .setMessage(activity.getString(R.string.env_restart_prompt_msg))
            .setPositiveButton(activity.getString(R.string.env_restart_now)) { _, _ ->
                onRestartEnv(envId)
            }
            .setNegativeButton(activity.getString(R.string.env_restart_later), null)
            .show()
    }

    /**
     * Mandatory 2-step risk confirmation (Explicit warning + user checkbox + Android 11+ permission)
     * before enabling host shared storage mount on any environment.
     */
    private fun confirmHostStorageRisk(mode: HostStorageMode, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(
                activity,
                activity.getString(R.string.env_storage_android_version_unsupported),
                Toast.LENGTH_LONG
            ).show()
            onResult(false)
            return
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }
        val bodyRes = if (mode == HostStorageMode.FULL) {
            R.string.env_storage_risk_body_full
        } else {
            R.string.env_storage_risk_body_scoped
        }
        container.addView(TextView(activity).apply {
            text = activity.getString(bodyRes)
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(0f, 1.25f)
        })
        val ackCb = CheckBox(activity).apply {
            text = activity.getString(R.string.env_storage_risk_checkbox)
            setTextColor(Color.parseColor("#FCA5A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
            setPadding(0, dp(12), 0, 0)
        }
        container.addView(ackCb)

        val alert = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.env_storage_risk_title))
            .setView(container)
            .setNegativeButton(activity.getString(R.string.btn_cancel)) { _, _ -> onResult(false) }
            .setPositiveButton(activity.getString(R.string.env_storage_risk_confirm)) { _, _ ->
                if (EnvironmentStore.hasAllFilesAccess()) {
                    onResult(true)
                } else {
                    onRequestAllFilesPermission { granted ->
                        if (granted) {
                            Toast.makeText(
                                activity,
                                activity.getString(R.string.toast_storage_perm_granted),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                activity,
                                activity.getString(R.string.toast_storage_perm_denied),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        onResult(granted)
                    }
                }
            }
            .create()

        alert.setOnShowListener {
            val posBtn = alert.getButton(AlertDialog.BUTTON_POSITIVE)
            posBtn.isEnabled = false
            ackCb.setOnCheckedChangeListener { _, checked -> posBtn.isEnabled = checked }
        }
        alert.show()
    }

    private fun confirmDeleteEnv(env: EnvRecord) {
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.dialog_delete_title, env.name))
            .setMessage(activity.getString(R.string.dialog_delete_msg, env.name))
            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
            .setPositiveButton(activity.getString(R.string.btn_delete)) { _, _ ->
                activity.lifecycleScope.launch {
                    val (ok, msg) = BootstrapManager.deleteEnvironment(activity, env.id)
                    Toast.makeText(activity, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun confirmResetEnv(env: EnvRecord) {
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.dialog_reset_title))
            .setMessage(activity.getString(R.string.dialog_reset_msg, env.name))
            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
            .setPositiveButton(activity.getString(R.string.dialog_reset_confirm)) { _, _ ->
                onResetEnv(env.id)
            }
            .show()
    }

    fun showCapacityBlockedDialog(targetEnvId: String, makePrimary: Boolean) {
        val running = DaemonService.getAllRunning()
        if (running.isEmpty()) {
            onStartEnv(targetEnvId, makePrimary)
            return
        }
        val labels = running.map {
            activity.getString(R.string.dialog_capacity_stop_btn, it.envName)
        }.toTypedArray()

        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(activity.getString(R.string.dialog_capacity_title))
            .setItems(labels) { _, which ->
                val victim = running.getOrNull(which) ?: return@setItems
                activity.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        DaemonService.stopEnvSync(activity, victim.envId, markUserStopped = true)
                    }
                    onStartEnv(targetEnvId, makePrimary)
                }
            }
            .setNegativeButton(activity.getString(R.string.btn_cancel), null)
            .show()
    }

    private fun storageModeShort(mode: HostStorageMode): String = when (mode) {
        HostStorageMode.OFF -> activity.getString(R.string.env_config_storage_off)
        HostStorageMode.SCOPED -> activity.getString(R.string.env_config_storage_scoped)
        HostStorageMode.FULL -> activity.getString(R.string.env_config_storage_full)
    }

    private fun storageModeLabel(mode: HostStorageMode): String = when (mode) {
        HostStorageMode.OFF -> activity.getString(R.string.env_config_storage_off)
        HostStorageMode.SCOPED -> "/mnt/sdcard/{Download, Documents, Taseo}"
        HostStorageMode.FULL -> "/mnt/sdcard (Full Shared Storage)"
    }

    private fun formatStorageMb(mb: Long): String {
        return if (mb >= 1024L) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            "$mb MB"
        }
    }

    private fun formatFreeDiskSpace(context: Context): String {
        return try {
            val dir = File(context.noBackupFilesDir, "taseo-runtime").apply { if (!exists()) mkdirs() }
            val stat = StatFs(dir.absolutePath)
            val gb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
            String.format(Locale.US, "%.1f GB", gb)
        } catch (_: Exception) {
            "?"
        }
    }

    private fun createChip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(activity).apply {
            text = label
            setTextColor(if (selected) Color.parseColor("#0B0C0E") else Color.parseColor("#D1D5DB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundedBox(
                fillHex = if (selected) "#F59E0B" else "#1B1F27",
                strokeHex = if (selected) "#F59E0B" else "#2A303C",
                radiusDp = 99
            )
            setOnClickListener { onClick() }
        }
    }

    private fun createPillButton(
        text: String,
        bgHex: String,
        fgHex: String,
        bold: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit
    ): Button {
        return Button(activity).apply {
            this.text = text
            isAllCaps = false
            isEnabled = enabled
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = roundedBox(bgHex, bgHex, 10)
            minHeight = dp(36)
            minimumHeight = dp(36)
            minWidth = dp(60)
            minimumWidth = dp(60)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun roundedBox(
        fillHex: String,
        strokeHex: String,
        radiusDp: Int,
        strokeWidthDp: Float = 1f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke((strokeWidthDp * activity.resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun View.marginEndDp(v: Int) {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(v) }
    }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()
}
