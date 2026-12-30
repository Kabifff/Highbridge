// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.desktop

import org.highbridge.app.pro.field.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.highbridge.app.pro.Geo
import java.util.Locale
import java.io.File

private fun num(s: String) = s.trim().replace(',','.').toDouble()
private fun fmt(n: Double, decimals: Int = 2) = String.format(Locale.ROOT,"%.${decimals}f",n)

@Composable
private fun CalcField(label: String, value: String, change: (String)->Unit) {
    OutlinedTextField(value,{change(it.take(20))},Modifier.width(170.dp),singleLine=true,label={Text(label)})
}
@Composable
private fun CalcResult(compute: () -> String) {
    SelectionContainer { Text(runCatching(compute).getOrElse { "Enter valid values." }) }
}
@Composable
fun RfLab() {
    var frequency by remember { mutableStateOf("146.52") }
    SectionCard("Antenna and coax dimensions", "Free-space dimensions; velocity factor is an estimate. Trim and measure the finished antenna.") {
        var vf by remember { mutableStateOf("0.95") }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Frequency MHz",frequency){frequency=it}; CalcField("Velocity factor",vf){vf=it}
        }
        CalcResult {
            val f=num(frequency); val v=num(vf)
            val q=RadioMath.antennaM(f,.25,v); val h=RadioMath.antennaM(f,.5,v)
            "Wavelength: ${fmt(RadioMath.wavelengthM(f),3)} m\nQuarter-wave: ${fmt(q,3)} m / ${fmt(q*39.3700787)} in\nHalf-wave dipole total: ${fmt(h,3)} m; each leg: ${fmt(h/2,3)} m\nFull-wave loop: ${fmt(RadioMath.antennaM(f,1.0,v),3)} m"
        }
    }
    SectionCard("Transmitter power, feedline and EIRP", "Use the actual transmitter output, antenna gain and total feedline loss. These are estimates, not a regulatory compliance check.") {
        var watts by remember { mutableStateOf("5") }; var gain by remember { mutableStateOf("2.15") }; var loss by remember { mutableStateOf("1") }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Power W",watts){watts=it}; CalcField("Gain dBi",gain){gain=it}; CalcField("Loss dB",loss){loss=it}
        }
        CalcResult {
            val dbm=RadioMath.wattsToDbm(num(watts)); val eirp=RadioMath.eirpDbm(num(watts),num(gain),num(loss))
            "TX: ${fmt(dbm)} dBm\nEIRP: ${fmt(eirp)} dBm / ${fmt(RadioMath.dbmToWatts(eirp))} W\nERP: ${fmt(RadioMath.dbmToWatts(eirp-2.15))} W"
        }
    }
    SectionCard("SWR and mismatch", "Mismatch only; excludes additional feedline losses.") {
        var swr by remember { mutableStateOf("1.5") }
        CalcField("VSWR",swr){swr=it}
        CalcResult { val v=num(swr); "Reflected power: ${fmt(RadioMath.reflectedPercent(v))}%\nMismatch loss: ${fmt(RadioMath.mismatchLossDb(v),3)} dB" }
    }
    SectionCard("Path loss and Fresnel clearance", "Free-space estimate; foliage, buildings, diffraction and interference can greatly reduce signal.") {
        var km by remember { mutableStateOf("10") }
        var heightA by remember { mutableStateOf("10") }; var heightB by remember { mutableStateOf("10") }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Distance km",km){km=it}; CalcField("Antenna A m",heightA){heightA=it}; CalcField("Antenna B m",heightB){heightB=it}
        }
        Text("Uses the frequency from the antenna calculator.")
        CalcResult {
            val f=num(frequency); val d=num(km); val r=RadioMath.fresnelM(f,d/2,d/2)
            "Free-space loss: ${fmt(RadioMath.fsplDb(f,d))} dB\nMidpoint Fresnel radius: ${fmt(r)} m; 60% clearance: ${fmt(.6*r)} m\nApproximate radio horizon: ${fmt(RadioMath.horizonKm(num(heightA),num(heightB)))} km (4/3 Earth radius)"
        }
    }
    SectionCard("Field battery runtime", "Average-current estimate, excluding temperature, aging and conversion losses unless accounted for in usable capacity.") {
        var ah by remember { mutableStateOf("10") }; var tx by remember { mutableStateOf("2") }; var rx by remember { mutableStateOf("0.3") }
        var idle by remember { mutableStateOf("0.05") }; var txPct by remember { mutableStateOf("5") }; var rxPct by remember { mutableStateOf("45") }; var usable by remember { mutableStateOf("80") }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Capacity Ah",ah){ah=it}; CalcField("TX amps",tx){tx=it}; CalcField("RX amps",rx){rx=it} }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Idle amps",idle){idle=it}; CalcField("TX %",txPct){txPct=it}; CalcField("RX %",rxPct){rxPct=it} }
        CalcField("Usable %",usable){usable=it}
        CalcResult { "Estimated runtime: ${fmt(RadioMath.runtimeHours(num(ah),num(tx),num(rx),num(idle),num(txPct),num(rxPct),num(usable)))} hours" }
    }
}

@Composable
fun HamReferenceTools() {
    var a by remember { mutableStateOf("EN34") }; var b by remember { mutableStateOf("EN35") }
    SectionCard("Grid-to-grid navigation", "Uses the center of each Maidenhead grid; bearings are true north, not magnetic.") {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Your grid",a){a=it}; CalcField("Other grid",b){b=it} }
        CalcResult {
            val (la,lo)=RadioMath.gridCenter(a); val (lb,lob)=RadioMath.gridCenter(b)
            val distance=Geo.distanceM(la,lo,lb,lob)/1000
            val bearing=if(distance<.001) "Same location" else fmt(Geo.bearingDeg(la,lo,lb,lob),1)+"° true"
            "Grid A center: ${fmt(la,5)}, ${fmt(lo,5)}\nGrid B center: ${fmt(lb,5)}, ${fmt(lob,5)}\nDistance: ${fmt(distance)} km / ${fmt(distance/1.609344)} mi\nInitial bearing: $bearing"
        }
    }
    SectionCard("Phonetics and operating reference", "Common radiotelephony phonetics and Q codes; actual usage depends on mode and local practice.") {
        var call by remember { mutableStateOf("") }
        val letters="Alfa Bravo Charlie Delta Echo Foxtrot Golf Hotel India Juliett Kilo Lima Mike November Oscar Papa Quebec Romeo Sierra Tango Uniform Victor Whiskey X-ray Yankee Zulu".split(" ")
        OutlinedTextField(call,{call=it.uppercase(Locale.ROOT).take(40)},Modifier.fillMaxWidth(),label={Text("Call sign or text")})
        SelectionContainer { Text(call.map { if(it in 'A'..'Z') letters[it-'A'] else it.toString() }.joinToString(" ")) }
        Text("QTH: location · QSL: acknowledge · QRM: interference · QRN: static · QRP: reduce power · QSY: change frequency · QRT: stop sending · QRZ: who is calling?")
        Text("RST: readability 1–5, strength 1–9, tone 1–9 (CW). Voice reports generally use RS.")
    }
}

@Composable
fun QsoLogTool(hub: Hub) {
    val log = remember(hub) { LocalQsoLog(File(hub.store.dir,"qso-log.json")) }
    val initial = remember(log) { runCatching { log.load() } }
    var entries by remember(log) { mutableStateOf(initial.getOrDefault(emptyList())) }
    var error by remember(log) { mutableStateOf(initial.exceptionOrNull()?.message) }
    var call by remember { mutableStateOf("") }; var mhz by remember { mutableStateOf("146.52") }
    var mode by remember { mutableStateOf("FM") }; var sent by remember { mutableStateOf("59") }; var received by remember { mutableStateOf("59") }
    SectionCard("Amateur radio logbook", "Records contacts locally, with UTC timestamps. This does not transmit, submit contacts online or confirm license privileges.") {
        if(initial.isFailure) Text("Could not read the saved log. It has not been overwritten; recover qso-log.json before adding contacts.",color=MaterialTheme.colorScheme.error)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Call sign",call){call=it.uppercase(Locale.ROOT)}; CalcField("Frequency MHz",mhz){mhz=it} }
        Picker("Mode",QsoExport.modes.map { it to it },mode){mode=it}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Sent RST",sent){sent=it}; CalcField("Received RST",received){received=it} }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(enabled=initial.isSuccess,onClick={
                runCatching {
                    val q=Qso(call.trim(),num(mhz),mode,sent.trim().uppercase(Locale.ROOT),received.trim().uppercase(Locale.ROOT))
                    val updated=entries+q; log.save(updated); entries=updated; call=""; error=null
                }.onFailure { error=it.message ?: "Could not save contact" }
            }) { Text("Log contact") }
            OutlinedButton(enabled=entries.isNotEmpty(),onClick={
                val file=saveFile("Export ADIF","highbridge-log.adi") ?: return@OutlinedButton
                runCatching { file.writeText(QsoExport.adif(entries)); error=null }.onFailure { error=it.message }
            }) { Text("Export ADIF") }
        }
        error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        Text("${entries.size} contacts · ${entries.map { it.call }.distinct().size} unique call signs")
        entries.takeLast(100).asReversed().forEach { q ->
            HorizontalDivider()
            Text("${q.call} · ${q.mhz} MHz · ${q.mode} · ${q.sent}/${q.received}")
            Text(q.time.toString(),style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun MeshDiagnosticsTool(hub: Hub) {
    val nodes by hub.nodes.collectAsState()
    val states by hub.states.collectAsState()
    val log by hub.log.collectAsState()
    var query by remember { mutableStateOf("") }
    var coords by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(nodes.values.toList()) }
    var logSnapshot by remember { mutableStateOf(log) }
    LaunchedEffect(nodes,log,paused) { if(!paused) { snapshot=nodes.values.toList(); logSnapshot=log } }
    val visible=snapshot.filter { nodeMatches(it,query) }.sortedByDescending { it.lastHeardMs }
    SectionCard("Network health", "Local observations reported by connected radios. This is not an over-the-air packet capture.") {
        states.forEach { (p,st) -> Text("${p.shortTag}: ${st::class.simpleName}") }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("${visible.size} matching nodes",Modifier.weight(1f))
            Text("Pause"); Switch(paused,{paused=it})
        }
        Text("Low battery (≤20%): ${visible.count { (it.batteryPct ?: 101) <= 20 }} · Weak signal (≤−110 dBm): ${visible.count { (it.rssi ?: 0) <= -110 }}")
        OutlinedTextField(query,{query=it.take(100)},Modifier.fillMaxWidth(),label={Text("Filter nodes")})
        Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(coords,{coords=it}); Text("Include coordinates in exported report") }
        OutlinedButton(enabled=visible.isNotEmpty(),onClick={
            val file=saveFile("Export node diagnostics","highbridge-nodes.csv") ?: return@OutlinedButton
            result=runCatching { file.writeText(NodeReport.csv(visible,coords)); "Report saved" }.getOrElse { "Export failed: "+it.message }
        }) { Text("Export node CSV") }
        if(result.isNotBlank()) Text(result)
        visible.take(100).forEach { n ->
            HorizontalDivider()
            Row(verticalAlignment=Alignment.CenterVertically) {
                ProtocolTag(n.protocol); Spacer(Modifier.width(8.dp))
                Text(n.longName,Modifier.weight(1f))
                Text("${n.rssi ?: "—"} dBm · ${n.snr ?: "—"} dB · ${n.batteryPct ?: "—"}% · ${n.hopsAway} hops")
            }
        }
    }
    SectionCard("Recent application events", "May contain radio identifiers and other private information. Review before sharing.") {
        if(logSnapshot.isEmpty()) Text("No events yet.")
        SelectionContainer { Text(logSnapshot.takeLast(100).asReversed().joinToString("\n"),style=MaterialTheme.typography.bodySmall) }
    }
}
