package com.carpark.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.carpark.app.alarm.AlarmScheduler
import com.carpark.app.alarm.Notifier
import com.carpark.app.data.AppSettings
import com.carpark.app.sensors.BluetoothCarReceiver
import com.carpark.app.sensors.Sensors
import com.carpark.app.sensors.has
import com.carpark.app.ui.CarparkTheme
import com.carpark.app.ui.PayActivity
import com.carpark.core.Emirate
import com.carpark.core.EndReason
import com.carpark.core.ParkingSession
import com.carpark.core.ParkingZone
import com.carpark.core.Presence
import com.carpark.core.Savings
import com.carpark.core.SmsComposer
import com.carpark.core.TariffCalendar
import com.carpark.core.UAE_ZONE
import com.carpark.core.Vehicle
import com.carpark.core.ZoneCategory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CarparkTheme { CarparkApp() } }
    }
}

private enum class Tab { HOME, SETUP, HISTORY }

@Composable
private fun CarparkApp() {
    val brain = Brain.get(LocalContext.current)
    val vehicle by brain.store.vehicle.collectAsState()
    var tab by rememberSaveable { mutableStateOf(if (vehicle == null) Tab.SETUP else Tab.HOME) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == Tab.HOME, { tab = Tab.HOME }, { Icon(Icons.Filled.Home, null) }, label = { Text(stringResource(R.string.tab_home)) })
                NavigationBarItem(tab == Tab.SETUP, { tab = Tab.SETUP }, { Icon(Icons.Filled.Settings, null) }, label = { Text(stringResource(R.string.tab_setup)) })
                @Suppress("DEPRECATION")
                NavigationBarItem(tab == Tab.HISTORY, { tab = Tab.HISTORY }, { Icon(Icons.Filled.List, null) }, label = { Text(stringResource(R.string.tab_history)) })
            }
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (tab) {
                Tab.HOME -> HomeScreen(brain, onGoToSetup = { tab = Tab.SETUP })
                Tab.SETUP -> SetupScreen(brain)
                Tab.HISTORY -> HistoryScreen(brain)
            }
        }
    }
}

// ============================================================================================
// Home
// ============================================================================================

@Composable
private fun HomeScreen(brain: Brain, onGoToSetup: () -> Unit) {
    val session by brain.store.session.collectAsState()
    val vehicle by brain.store.vehicle.collectAsState()
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    if (vehicle == null) {
        Card(Modifier.fillMaxWidth().clickable { onGoToSetup() }) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.setup_needed_title), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.setup_needed_text))
            }
        }
    }
    val s = session
    if (s != null) ActiveSessionCard(brain, s) else StartParkingCard(brain, vehicle)
    SavingsCard(brain)
}

@Composable
private fun ActiveSessionCard(brain: Brain, session: ParkingSession) {
    val context = LocalContext.current
    val settings by brain.store.settings.collectAsState()
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = Instant.now() } }
    val assessment = remember(session, now.epochSecond / 15) { brain.assess(session) }
    val left = Duration.between(now, session.paidUntil)

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.parked_in, session.zone.emirate.displayName, session.zone.code.ifBlank { zoneLabel(session.zone) }),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (left.isNegative) stringResource(R.string.time_up) else formatCountdown(left),
                fontSize = 44.sp, fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.paid_until, Notifier.clock(session.paidUntil)))
            val (icon, label) = when (assessment.presence) {
                Presence.STILL_PARKED -> "🅿️" to stringResource(R.string.presence_parked)
                Presence.DROVE_AWAY -> "🚗💨" to stringResource(R.string.presence_left)
                Presence.UNCERTAIN -> "❓" to stringResource(R.string.presence_unsure)
            }
            Text("$icon $label", fontWeight = FontWeight.SemiBold)
            assessment.reasons.lastOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            context.startActivity(Intent(context, PayActivity::class.java).putExtra(PayActivity.EXTRA_MODE, PayActivity.MODE_SMS_EXTEND))
        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_pay_sms)) }
        settings.paymentAppLabel?.let { label ->
            FilledTonalButton(onClick = { Launch.paymentApp(context, settings.paymentAppPackage) }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_open_app, label))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { brain.extend(1) }, Modifier.weight(1f)) { Text(stringResource(R.string.action_paid_1h)) }
            OutlinedButton(onClick = { brain.extend(2) }, Modifier.weight(1f)) { Text(stringResource(R.string.action_paid_2h)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { brain.userLeft() }, Modifier.weight(1f)) { Text(stringResource(R.string.action_left)) }
            session.location?.let { spot ->
                OutlinedButton(onClick = { Launch.walkTo(context, spot) }, Modifier.weight(1f)) { Text(stringResource(R.string.action_find_car)) }
            }
        }
        if (assessment.presence != Presence.STILL_PARKED) {
            TextButton(onClick = { brain.userStillParked() }) { Text(stringResource(R.string.action_still_here)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartParkingCard(brain: Brain, vehicle: Vehicle?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by brain.store.settings.collectAsState()
    val last = settings.lastZone
    var emirate by remember { mutableStateOf(last.emirate) }
    var dubaiCode by remember { mutableStateOf(if (last.emirate == Emirate.DUBAI) last.code else "") }
    var otherCode by remember { mutableStateOf(if (last.emirate != Emirate.DUBAI) last.code else "") }
    var premiumOrBlue by remember {
        mutableStateOf(last.category == ZoneCategory.ABU_DHABI_PREMIUM || last.category == ZoneCategory.SHARJAH_BLUE)
    }
    var hours by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }

    val zone = when (emirate) {
        Emirate.DUBAI -> ParkingZone.dubai(dubaiCode)
        Emirate.ABU_DHABI -> ParkingZone.abuDhabi(otherCode, premium = premiumOrBlue)
        Emirate.SHARJAH -> ParkingZone.sharjah(otherCode, blueSign = premiumOrBlue)
    }
    val calendar = remember(settings.holidays) { TariffCalendar(settings.holidays) }
    val paidNow = calendar.isPaid(zone, Instant.now())
    val zoneValid = emirate != Emirate.DUBAI || Regex("^\\d{2,4}[A-Z]{1,2}$").matches(zone.code)

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    fun start(paySms: Boolean) {
        if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        if (paySms) {
            if (vehicle == null) {
                Toast.makeText(context, R.string.add_plate_first, Toast.LENGTH_LONG).show()
                return
            }
            if (!Launch.sms(context, SmsComposer.start(vehicle, zone, hours))) {
                Toast.makeText(context, R.string.no_sms_app, Toast.LENGTH_LONG).show()
                return
            }
        }
        busy = true
        scope.launch {
            val fix = Sensors.currentLocation(context, timeoutMs = 8_000)
            brain.startSession(zone, hours, fix)
            busy = false
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.start_title), style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Emirate.entries.forEach { e ->
                    FilterChip(selected = emirate == e, onClick = { emirate = e }, label = { Text(e.displayName) })
                }
            }
            when (emirate) {
                Emirate.DUBAI -> OutlinedTextField(
                    value = dubaiCode,
                    onValueChange = { dubaiCode = it.uppercase().take(6) },
                    label = { Text(stringResource(R.string.zone_code_label)) },
                    supportingText = { Text(stringResource(R.string.zone_code_help)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                Emirate.ABU_DHABI, Emirate.SHARJAH -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val (a, b) = if (emirate == Emirate.ABU_DHABI) {
                            stringResource(R.string.zone_standard) to stringResource(R.string.zone_premium)
                        } else {
                            stringResource(R.string.zone_yellow) to stringResource(R.string.zone_blue)
                        }
                        FilterChip(selected = !premiumOrBlue, onClick = { premiumOrBlue = false }, label = { Text(a) })
                        FilterChip(selected = premiumOrBlue, onClick = { premiumOrBlue = true }, label = { Text(b) })
                    }
                    OutlinedTextField(
                        value = otherCode,
                        onValueChange = { otherCode = it.uppercase().take(8) },
                        label = { Text(stringResource(R.string.zone_optional_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Text(stringResource(R.string.hours_label))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..4).forEach { h -> FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text("$h h") }) }
            }
            if (!paidNow) {
                Text(stringResource(R.string.free_now), color = MaterialTheme.colorScheme.primary)
            }
            calendar.rules(zone).maxStay?.let {
                Text(stringResource(R.string.max_stay, it.toHours()), style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { start(paySms = true) }, enabled = zoneValid && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.start_pay_sms, UaeSms.number(emirate)))
            }
            OutlinedButton(onClick = { start(paySms = false) }, enabled = zoneValid && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.start_already_paid))
            }
            if (vehicle != null && zoneValid) {
                Text(
                    stringResource(R.string.sms_preview, SmsComposer.start(vehicle, zone, hours).body),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private object UaeSms {
    fun number(e: Emirate) = com.carpark.core.UaeParkingRules.sms(e).number
}

@Composable
private fun SavingsCard(brain: Brain) {
    val history by brain.store.history.collectAsState()
    val session by brain.store.session.collectAsState()
    val summary = Savings.summarize(history + listOfNotNull(session))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.savings_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.savings_text, summary.finesAvoided, summary.aedSaved))
            Text(stringResource(R.string.savings_auto, summary.autoEndedSessions), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ============================================================================================
// Setup
// ============================================================================================

@Composable
private fun SetupScreen(brain: Brain) {
    Text(stringResource(R.string.tab_setup), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    PermissionsCard()
    VehicleCard(brain)
    CarBluetoothCard(brain)
    PaymentAppCard(brain)
    AlertsCard(brain)
    HolidaysCard(brain)
    Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall)
}

private data class PermissionRow(val label: Int, val granted: Boolean, val onFix: () -> Unit)

@Composable
private fun PermissionsCard() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    fun openSettings(action: String, withPackage: Boolean = true) {
        val intent = Intent(action).apply { if (withPackage) data = Uri.parse("package:${context.packageName}") }
        runCatching { context.startActivity(intent) }.onFailure {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    }

    val rows = remember(refresh) { buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(PermissionRow(R.string.perm_notifications, context.has(Manifest.permission.POST_NOTIFICATIONS)) {
                request.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            })
        }
        add(PermissionRow(R.string.perm_location, context.has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        })
        if (Build.VERSION.SDK_INT >= 29) {
            add(PermissionRow(R.string.perm_background_location, context.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
                if (Build.VERSION.SDK_INT >= 30) openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                else request.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            })
            add(PermissionRow(R.string.perm_activity, context.has(Manifest.permission.ACTIVITY_RECOGNITION)) {
                request.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
            })
        }
        if (Build.VERSION.SDK_INT >= 31) {
            add(PermissionRow(R.string.perm_bluetooth, context.has(Manifest.permission.BLUETOOTH_CONNECT)) {
                request.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            })
            add(PermissionRow(R.string.perm_exact_alarm, AlarmScheduler.canScheduleExact(context)) {
                openSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            })
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val nm = context.getSystemService(NotificationManager::class.java)
            add(PermissionRow(R.string.perm_full_screen, nm.canUseFullScreenIntent()) {
                openSettings(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            })
        }
        val pm = context.getSystemService(PowerManager::class.java)
        add(PermissionRow(R.string.perm_battery, pm.isIgnoringBatteryOptimizations(context.packageName)) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, withPackage = false)
        })
    } }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.perm_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.perm_why), style = MaterialTheme.typography.bodySmall)
            rows.forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (row.granted) "✅" else "⚠️")
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(row.label), Modifier.weight(1f))
                    if (!row.granted) TextButton(onClick = row.onFix) { Text(stringResource(R.string.allow)) }
                }
            }
        }
    }
}

@Composable
private fun VehicleCard(brain: Brain) {
    val vehicle by brain.store.vehicle.collectAsState()
    var source by remember(vehicle) { mutableStateOf(vehicle?.source ?: "DXB") }
    var code by remember(vehicle) { mutableStateOf(vehicle?.code ?: "") }
    var number by remember(vehicle) { mutableStateOf(vehicle?.number ?: "") }
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.vehicle_title), style = MaterialTheme.typography.titleMedium)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("DXB", "AUH", "SHJ", "AJM", "RAK", "FUJ", "UAQ").forEach { s ->
                    FilterChip(selected = source == s, onClick = { source = s }, label = { Text(s) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    code, { code = it.uppercase().take(3) }, Modifier.weight(1f),
                    label = { Text(stringResource(R.string.plate_code)) }, singleLine = true,
                )
                OutlinedTextField(
                    number, { number = it.filter(Char::isDigit).take(6) }, Modifier.weight(2f),
                    label = { Text(stringResource(R.string.plate_number)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            Button(
                onClick = {
                    val base = vehicle ?: Vehicle(source, code, number)
                    brain.store.saveVehicle(base.copy(source = source, code = code, number = number))
                    Toast.makeText(context, R.string.saved, Toast.LENGTH_SHORT).show()
                },
                enabled = number.length >= 1,
            ) { Text(stringResource(R.string.save)) }
        }
    }
}

@Composable
private fun CarBluetoothCard(brain: Brain) {
    val context = LocalContext.current
    val vehicle by brain.store.vehicle.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val devices = remember(refresh) { BluetoothCarReceiver.pairedDevices(context) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.bt_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.bt_why), style = MaterialTheme.typography.bodySmall)
            if (vehicle == null) {
                Text(stringResource(R.string.add_plate_first))
            } else if (devices.isEmpty()) {
                Text(stringResource(R.string.bt_none))
            } else {
                val v = vehicle!!
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
                    brain.store.saveVehicle(v.copy(bluetoothAddress = null, bluetoothName = null))
                }) {
                    RadioButton(selected = v.bluetoothAddress == null, onClick = null)
                    Text(stringResource(R.string.bt_no_car))
                }
                devices.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        brain.store.saveVehicle(v.copy(bluetoothAddress = d.address, bluetoothName = d.name))
                    }) {
                        RadioButton(selected = v.bluetoothAddress.equals(d.address, ignoreCase = true), onClick = null)
                        Text(d.name + if (d.looksLikeCar) "  🚗" else "")
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentAppCard(brain: Brain) {
    val context = LocalContext.current
    val settings by brain.store.settings.collectAsState()
    var picking by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.payapp_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.payapp_why), style = MaterialTheme.typography.bodySmall)
            Text(settings.paymentAppLabel ?: stringResource(R.string.payapp_none))
            OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.payapp_choose)) }
        }
    }
    if (picking) {
        val apps = remember { Launch.launcherApps(context) }
        AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.payapp_choose)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        brain.store.saveSettings(settings.copy(paymentAppPackage = null, paymentAppLabel = null)); picking = false
                    }) { Text(stringResource(R.string.payapp_none)) }
                    apps.forEach { app ->
                        TextButton(onClick = {
                            brain.store.saveSettings(settings.copy(paymentAppPackage = app.packageName, paymentAppLabel = app.label))
                            picking = false
                        }) { Text(app.label) }
                    }
                }
            },
        )
    }
}

@Composable
private fun AlertsCard(brain: Brain) {
    val context = LocalContext.current
    val settings by brain.store.settings.collectAsState()
    fun save(s: AppSettings) = brain.store.saveSettings(s)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alerts_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.alerts_gentle))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 20).forEach { m ->
                    FilterChip(settings.gentleLeadMinutes == m, { save(settings.copy(gentleLeadMinutes = m)) }, { Text("$m min") })
                }
            }
            Text(stringResource(R.string.alerts_loud))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 8).forEach { m ->
                    FilterChip(settings.loudLeadMinutes == m, { save(settings.copy(loudLeadMinutes = m)) }, { Text("$m min") })
                }
            }
            SwitchRow(stringResource(R.string.alerts_detect), settings.detectParking) { save(settings.copy(detectParking = it)) }
            SwitchRow(stringResource(R.string.alerts_strict), settings.strictMode) { save(settings.copy(strictMode = it)) }
            Button(onClick = { Notifier.showTestAlarm(context) }) { Text(stringResource(R.string.alerts_test)) }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HolidaysCard(brain: Brain) {
    val settings by brain.store.settings.collectAsState()
    var picking by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.holidays_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.holidays_why), style = MaterialTheme.typography.bodySmall)
            settings.holidays.sorted().forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy")), Modifier.weight(1f))
                    TextButton(onClick = { brain.store.saveSettings(settings.copy(holidays = settings.holidays - d)) }) {
                        Text(stringResource(R.string.remove))
                    }
                }
            }
            OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.holidays_add)) }
        }
    }
    if (picking) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        brain.store.saveSettings(settings.copy(holidays = settings.holidays + date))
                    }
                    picking = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

// ============================================================================================
// History
// ============================================================================================

@Composable
private fun HistoryScreen(brain: Brain) {
    val history by brain.store.history.collectAsState()
    Text(stringResource(R.string.tab_history), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    SavingsCard(brain)
    if (history.isEmpty()) Text(stringResource(R.string.history_empty))
    val fmt = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")
    history.forEach { s ->
        Column(Modifier.fillMaxWidth()) {
            Text(
                "${LocalDateTime.ofInstant(s.parkedAt, UAE_ZONE).format(fmt)} · ${s.zone.emirate.displayName} ${s.zone.code.ifBlank { zoneLabel(s.zone) }}",
                fontWeight = FontWeight.SemiBold,
            )
            val end = s.endedAt ?: s.paidUntil
            val reason = when (s.endReason) {
                EndReason.DROVE_AWAY -> stringResource(R.string.end_drove)
                EndReason.USER_LEFT -> stringResource(R.string.end_user)
                EndReason.FREE_TIME -> stringResource(R.string.end_free)
                EndReason.EXPIRED -> stringResource(R.string.end_expired)
                null -> ""
            }
            Text(
                stringResource(R.string.history_line, formatCountdown(Duration.between(s.parkedAt, end)), s.extensions, reason),
                style = MaterialTheme.typography.bodySmall,
            )
            if (s.savedByAlarm > 0) Text(stringResource(R.string.history_saved, s.savedByAlarm), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
        }
    }
}

// ============================================================================================

@Composable
private fun zoneLabel(zone: ParkingZone): String = when (zone.category) {
    ZoneCategory.ABU_DHABI_PREMIUM -> stringResource(R.string.zone_premium)
    ZoneCategory.ABU_DHABI_STANDARD -> stringResource(R.string.zone_standard)
    ZoneCategory.SHARJAH_BLUE -> stringResource(R.string.zone_blue)
    ZoneCategory.SHARJAH_YELLOW -> stringResource(R.string.zone_yellow)
    else -> zone.code
}

private fun formatCountdown(d: Duration): String {
    val s = d.seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
