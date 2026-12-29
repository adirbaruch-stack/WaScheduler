package com.adir.wascheduler

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.DayOfWeek

private val DAYS = listOf(
    DayOfWeek.SUNDAY to "א", DayOfWeek.MONDAY to "ב", DayOfWeek.TUESDAY to "ג",
    DayOfWeek.WEDNESDAY to "ד", DayOfWeek.THURSDAY to "ה", DayOfWeek.FRIDAY to "ו",
    DayOfWeek.SATURDAY to "ש")
private fun bit(d: DayOfWeek) = 1 shl (d.value - 1)
private fun time(h: Int, m: Int) = "%02d:%02d".format(h, m)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { Screen() }
                }
            }
        }
    }

    @Composable
    private fun Screen() {
        val tasks by remember { Db.dao(this@MainActivity).observe() }.collectAsState(emptyList())
        val scope = rememberCoroutineScope()
        var message by rememberSaveable { mutableStateOf("") }
        var recipient by rememberSaveable { mutableStateOf("") }
        var hour by rememberSaveable { mutableIntStateOf(9) }
        var minute by rememberSaveable { mutableIntStateOf(0) }
        var days by rememberSaveable { mutableIntStateOf(0) }

        LazyColumn(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        Modifier.fillMaxWidth()) { Text("פתח הגדרות נגישות") }
                    OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(),
                        label = { Text("הודעה") }, minLines = 3)
                    OutlinedTextField(recipient, { recipient = it }, Modifier.fillMaxWidth(),
                        label = { Text("טלפון בינלאומי או שם קבוצה מדויק") }, singleLine = true)
                    Button({
                        TimePickerDialog(this@MainActivity, { _, h, m -> hour = h; minute = m }, hour, minute, true).show()
                    }) { Text("שעה: ${time(hour, minute)}") }
                    FilterChip(days == 0, { days = 0 }, { Text("ללא חזרה / חד פעמי") })
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        DAYS.forEach { (day, label) ->
                            FilterChip(days and bit(day) != 0, { days = days xor bit(day) }, { Text(label) })
                        }
                    }
                    Button({
                        // מסירים + רווחים ומקפים ממספר טלפון; שם קבוצה נשאר כמו שהוא
                        val digits = recipient.filterNot { it in "+ -()" }
                        val target = if (digits.isNotEmpty() && digits.all { it.isDigit() }) digits else recipient.trim()
                        val t = Task(message = message.trim(), recipient = target, hour = hour, minute = minute, days = days)
                                                if (t.message.isEmpty() || target.isEmpty() || (target.all { it.isDigit() } && (!t.isPhone || target.startsWith("0"))))                            Toast.makeText(this@MainActivity, "מלא הודעה ונמען. טלפון עם קידומת מדינה", Toast.LENGTH_LONG).show()
                        else scope.launch {
                            Scheduler.schedule(applicationContext, t)
                            message = ""
                        }
                    }, Modifier.fillMaxWidth()) { Text("שמור ותזמן") }
                    HorizontalDivider()
                }
            }
            items(tasks, key = { it.id }) { t ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val repeat = if (t.days == 0) "חד פעמי"
                                else DAYS.filter { t.days and bit(it.first) != 0 }.joinToString(" ") { it.second }
                            Text("${time(t.hour, t.minute)} · $repeat", style = MaterialTheme.typography.titleMedium)
                            Text(t.recipient)
                            Text(t.message, maxLines = 2)
                            Text("מחק", Modifier.clickable {
                                scope.launch { Scheduler.cancel(applicationContext, t); Db.dao(applicationContext).delete(t) }
                            }.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
                        }
                        Switch(t.enabled, { on ->
                            scope.launch {
                                if (on) Scheduler.schedule(applicationContext, t) else Scheduler.cancel(applicationContext, t)
                            }
                        })
                    }
                }
            }
        }
    }
}
