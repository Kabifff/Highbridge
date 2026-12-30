// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import org.highbridge.app.pro.Geo
import org.highbridge.app.pro.field.*

private fun num(s: String) = s.trim().replace(',','.').toDouble()
private fun fmt(n: Double, decimals: Int = 2) = String.format(Locale.ROOT,"%.${decimals}f",n)

@Composable
private fun CalcField(label: String, value: String, change: (String)->Unit) {
    OutlinedTextField(value,{change(it.take(20))},Modifier.width(138.dp),singleLine=true,label={Text(label)})
}
@Composable
private fun CalcResult(compute: () -> String) {
    SelectionContainer { Text(runCatching(compute).getOrElse { "Enter valid values." }) }
}
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun RfLab() = FieldPage("RF calculators") {
    var frequency by rememberSaveable { mutableStateOf("146.52") }
    FieldCard("Antenna and coax dimensions", "Free-space dimensions; velocity factor is an estimate. Trim and measure the finished antenna.") {
        var vf by rememberSaveable { mutableStateOf("0.95") }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Frequency MHz",frequency){frequency=it}; CalcField("Velocity factor",vf){vf=it}
        }
        CalcResult {
            val f=num(frequency); val v=num(vf)
            val q=RadioMath.antennaM(f,.25,v); val h=RadioMath.antennaM(f,.5,v)
            "Wavelength: ${fmt(RadioMath.wavelengthM(f),3)} m\nQuarter-wave: ${fmt(q,3)} m / ${fmt(q*39.3700787)} in\nHalf-wave dipole total: ${fmt(h,3)} m; each leg: ${fmt(h/2,3)} m\nFull-wave loop: ${fmt(RadioMath.antennaM(f,1.0,v),3)} m"
        }
    }
    FieldCard("Transmitter power, feedline and EIRP", "Use the actual transmitter output, antenna gain and total feedline loss. These are estimates, not a regulatory compliance check.") {
        var watts by rememberSaveable { mutableStateOf("5") }; var gain by rememberSaveable { mutableStateOf("2.15") }; var loss by rememberSaveable { mutableStateOf("1") }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Power W",watts){watts=it}; CalcField("Gain dBi",gain){gain=it}; CalcField("Loss dB",loss){loss=it}
        }
        CalcResult {
            val dbm=RadioMath.wattsToDbm(num(watts)); val eirp=RadioMath.eirpDbm(num(watts),num(gain),num(loss))
            "TX: ${fmt(dbm)} dBm\nEIRP: ${fmt(eirp)} dBm / ${fmt(RadioMath.dbmToWatts(eirp))} W\nERP: ${fmt(RadioMath.dbmToWatts(eirp-2.15))} W"
        }
    }
    FieldCard("SWR and mismatch", "Mismatch only; excludes additional feedline losses.") {
        var swr by rememberSaveable { mutableStateOf("1.5") }
        CalcField("VSWR",swr){swr=it}
        CalcResult { val v=num(swr); "Reflected power: ${fmt(RadioMath.reflectedPercent(v))}%\nMismatch loss: ${fmt(RadioMath.mismatchLossDb(v),3)} dB" }
    }
    FieldCard("Path loss and Fresnel clearance", "Free-space estimate; foliage, buildings, diffraction and interference can greatly reduce signal.") {
        var km by rememberSaveable { mutableStateOf("10") }
        var heightA by rememberSaveable { mutableStateOf("10") }; var heightB by rememberSaveable { mutableStateOf("10") }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CalcField("Distance km",km){km=it}; CalcField("Antenna A m",heightA){heightA=it}; CalcField("Antenna B m",heightB){heightB=it}
        }
        Text("Uses the frequency from the antenna calculator.")
        CalcResult {
            val f=num(frequency); val d=num(km); val r=RadioMath.fresnelM(f,d/2,d/2)
            "Free-space loss: ${fmt(RadioMath.fsplDb(f,d))} dB\nMidpoint Fresnel radius: ${fmt(r)} m; 60% clearance: ${fmt(.6*r)} m\nApproximate radio horizon: ${fmt(RadioMath.horizonKm(num(heightA),num(heightB)))} km (4/3 Earth radius)"
        }
    }
    FieldCard("Field battery runtime", "Average-current estimate, excluding temperature, aging and conversion losses unless accounted for in usable capacity.") {
        var ah by rememberSaveable { mutableStateOf("10") }; var tx by rememberSaveable { mutableStateOf("2") }; var rx by rememberSaveable { mutableStateOf("0.3") }
        var idle by rememberSaveable { mutableStateOf("0.05") }; var txPct by rememberSaveable { mutableStateOf("5") }; var rxPct by rememberSaveable { mutableStateOf("45") }; var usable by rememberSaveable { mutableStateOf("80") }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Capacity Ah",ah){ah=it}; CalcField("TX amps",tx){tx=it}; CalcField("RX amps",rx){rx=it} }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Idle amps",idle){idle=it}; CalcField("TX %",txPct){txPct=it}; CalcField("RX %",rxPct){rxPct=it} }
        CalcField("Usable %",usable){usable=it}
        CalcResult { "Estimated runtime: ${fmt(RadioMath.runtimeHours(num(ah),num(tx),num(rx),num(idle),num(txPct),num(rxPct),num(usable)))} hours" }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun HamReferenceTools() = FieldPage("Ham reference") {
    var a by rememberSaveable { mutableStateOf("EN34") }; var b by rememberSaveable { mutableStateOf("EN35") }
    FieldCard("Grid-to-grid navigation", "Uses the center of each Maidenhead grid; bearings are true north, not magnetic.") {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { CalcField("Your grid",a){a=it}; CalcField("Other grid",b){b=it} }
        CalcResult {
            val (la,lo)=RadioMath.gridCenter(a); val (lb,lob)=RadioMath.gridCenter(b)
            val distance=Geo.distanceM(la,lo,lb,lob)/1000
            val bearing=if(distance<.001) "Same location" else fmt(Geo.bearingDeg(la,lo,lb,lob),1)+"° true"
            "Grid A center: ${fmt(la,5)}, ${fmt(lo,5)}\nGrid B center: ${fmt(lb,5)}, ${fmt(lob,5)}\nDistance: ${fmt(distance)} km / ${fmt(distance/1.609344)} mi\nInitial bearing: $bearing"
        }
    }
    FieldCard("Coordinates to grid", "Enter decimal degrees. Use negative values for south and west.") {
        var lat by rememberSaveable { mutableStateOf("") }
        var lon by rememberSaveable { mutableStateOf("") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CalcField("Latitude", lat) { lat = it }
            CalcField("Longitude", lon) { lon = it }
        }
        if (lat.isNotBlank() && lon.isNotBlank()) CalcResult {
            val la = num(lat)
            val lo = num(lon)
            require(la in -90.0..90.0 && lo in -180.0..180.0)
            listOfNotNull("Maidenhead ${Geo.maidenhead(la, lo, 8)}", Geo.mgrs(la, lo)?.let { "MGRS $it" },
                Geo.utm(la, lo)?.let { "UTM $it" }).joinToString("\n")
        }
    }
    FieldCard("Phonetics and operating reference", "Common radiotelephony phonetics and Q codes; actual usage depends on mode and local practice.") {
        var call by rememberSaveable { mutableStateOf("") }
        val letters="Alfa Bravo Charlie Delta Echo Foxtrot Golf Hotel India Juliett Kilo Lima Mike November Oscar Papa Quebec Romeo Sierra Tango Uniform Victor Whiskey X-ray Yankee Zulu".split(" ")
        OutlinedTextField(call,{call=it.uppercase(Locale.ROOT).take(40)},Modifier.fillMaxWidth(),label={Text("Call sign or text")})
        SelectionContainer { Text(call.map { if(it in 'A'..'Z') letters[it-'A'] else it.toString() }.joinToString(" ")) }
        Text("QTH: location · QSL: acknowledge · QRM: interference · QRN: static · QRP: reduce power · QSY: change frequency · QRT: stop sending · QRZ: who is calling?")
        Text("RST: readability 1–5, strength 1–9, tone 1–9 (CW). Voice reports generally use RS.")
    }
}
