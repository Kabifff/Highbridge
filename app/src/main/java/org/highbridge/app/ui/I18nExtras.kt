// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.ui

/**
 * Spanish and Norwegian for reactions, repeats heard, link and place previews, blocking, the packet log, the
 * noise floor monitor and history charts (shared with the desktop app).
 */
object I18nExtras {
    val es: Map<String, String> = mapOf(
        "Heard 1 repeat" to "Se oyó 1 repetición",
        "Heard %d repeats" to "Se oyeron %d repeticiones",
        "Reached you %d ways" to "Te llegó por %d caminos",
        "Repeats heard" to "Repeticiones oídas",
        "Paths it took" to "Caminos que tomó",
        "Each line is a repeater your radio heard passing your message on, with how strong it was here." to
            "Cada línea es un repetidor que tu radio oyó retransmitir tu mensaje, con la intensidad con que llegó aquí.",
        "Each line is a copy of this message that reached your radio by a different route." to
            "Cada línea es una copia de este mensaje que llegó a tu radio por otra ruta.",
        "Direct" to "Directo",
        "Direct from the sender" to "Directo desde quien lo envió",
        "via" to "por",
        "of you" to "de ti",
        "Tap to show on the map" to "Toca para verlo en el mapa",
        "Place from a message" to "Lugar de un mensaje",
        "now" to "ahora",
        "low" to "mín.",
        "high" to "máx.",
        "Watch the noise floor" to "Vigilar el nivel de ruido",
        "Reads the radio's background noise every 3 seconds and draws it. Lower is quieter; a jump means something nearby is transmitting." to
            "Lee el ruido de fondo de la radio cada 3 segundos y lo dibuja. Más bajo es más silencioso; un salto significa que algo cercano está transmitiendo.",
        "This radio's firmware doesn't report its noise floor." to "El firmware de esta radio no informa su nivel de ruido.",
        "Last packet's signal" to "Señal del último paquete",
        "No readings saved yet. Each status or telemetry answer is added here." to
            "Aún no hay lecturas guardadas. Cada respuesta de estado o telemetría se añade aquí.",
        "Packets heard per hour" to "Paquetes oídos por hora",
        "Packets sent per hour" to "Paquetes enviados por hora",
        "Temperature" to "Temperatura",
        "Humidity" to "Humedad",
        "Air pressure" to "Presión del aire",
        "%d readings" to "%d lecturas",
        "Copy as CSV" to "Copiar como CSV",
        "Copied as CSV" to "Copiado como CSV",
        "Clear history" to "Borrar el historial",
        "History cleared" to "Historial borrado",
        "History" to "Historial",
        "Ask for status every 15 minutes while this is open" to "Pedir el estado cada 15 minutos mientras esto esté abierto",
        "Block" to "Bloquear",
        "Unblock" to "Desbloquear",
        "Blocked senders" to "Remitentes bloqueados",
        "Messages from these people are dropped and hidden, on every network." to
            "Los mensajes de estas personas se descartan y se ocultan, en todas las redes.",
        "Nobody is blocked. To block someone, open a message of theirs and choose Block." to
            "No hay nadie bloqueado. Para bloquear a alguien, abre uno de sus mensajes y elige Bloquear.",
        "Blocked. Unblock in Settings › Blocked senders." to "Bloqueado. Desbloquéalo en Ajustes › Remitentes bloqueados.",
        "Link previews and pictures" to "Vistas previas de enlaces e imágenes",
        "Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this phone's internet address. Secure (https) links only." to
            "Muestra el título y la imagen de los enlaces web en los mensajes, y las imágenes y GIF de los enlaces a imágenes. Necesita internet; el sitio ve la dirección de internet de este teléfono. Solo enlaces seguros (https).",
        "Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this computer's internet address. Secure (https) links only." to
            "Muestra el título y la imagen de los enlaces web en los mensajes, y las imágenes y GIF de los enlaces a imágenes. Necesita internet; el sitio ve la dirección de internet de esta computadora. Solo enlaces seguros (https).",
        "Packet log" to "Registro de paquetes",
        "Packet log (MeshCore)" to "Registro de paquetes (MeshCore)",
        "Every packet your radio hears, live: type, route, repeaters and signal" to "Cada paquete que oye tu radio, en vivo: tipo, ruta, repetidores y señal",
        "What your MeshCore radio hears on air" to "Lo que tu radio MeshCore oye en el aire",
        "Record packets" to "Registrar paquetes",
        "Keeps the last 500 on this phone while on. Messages stay encrypted; only the radio details show." to
            "Guarda los últimos 500 en este teléfono mientras esté activo. Los mensajes siguen cifrados; solo se ven los datos de radio.",
        "Connect a MeshCore radio to see its packets." to "Conecta una radio MeshCore para ver sus paquetes.",
        "%d packets" to "%d paquetes",
        "Path" to "Ruta",
        "Request" to "Solicitud",
        "Response" to "Respuesta",
        "Direct message" to "Mensaje directo",
        "Ack" to "Confirmación",
        "Channel message" to "Mensaje de canal",
        "Channel data" to "Datos de canal",
        "Anonymous request" to "Solicitud anónima",
        "Trace" to "Rastreo",
        "Multipart" to "Varias partes",
        "Control" to "Control",
        "Raw" to "Sin procesar",
        "Flood (region)" to "Inundación (región)",
        "Direct (region)" to "Directo (región)",
    )

    val nb: Map<String, String> = mapOf(
        "Heard 1 repeat" to "Hørte 1 repetisjon",
        "Heard %d repeats" to "Hørte %d repetisjoner",
        "Reached you %d ways" to "Nådde deg på %d måter",
        "Repeats heard" to "Repetisjoner hørt",
        "Paths it took" to "Veier den tok",
        "Each line is a repeater your radio heard passing your message on, with how strong it was here." to
            "Hver linje er en repeater radioen din hørte sende meldingen din videre, med hvor sterk den var her.",
        "Each line is a copy of this message that reached your radio by a different route." to
            "Hver linje er en kopi av denne meldingen som nådde radioen din en annen vei.",
        "Direct" to "Direkte",
        "Direct from the sender" to "Direkte fra avsenderen",
        "via" to "via",
        "of you" to "for deg",
        "Tap to show on the map" to "Trykk for å vise på kartet",
        "Place from a message" to "Sted fra en melding",
        "now" to "nå",
        "low" to "lav",
        "high" to "høy",
        "Watch the noise floor" to "Følg støygulvet",
        "Reads the radio's background noise every 3 seconds and draws it. Lower is quieter; a jump means something nearby is transmitting." to
            "Leser radioens bakgrunnsstøy hvert 3. sekund og tegner den. Lavere er roligere; et hopp betyr at noe i nærheten sender.",
        "This radio's firmware doesn't report its noise floor." to "Fastvaren i denne radioen oppgir ikke støygulvet.",
        "Last packet's signal" to "Signal fra siste pakke",
        "No readings saved yet. Each status or telemetry answer is added here." to
            "Ingen målinger lagret ennå. Hvert status- eller telemetrisvar legges til her.",
        "Packets heard per hour" to "Pakker hørt per time",
        "Packets sent per hour" to "Pakker sendt per time",
        "Temperature" to "Temperatur",
        "Humidity" to "Luftfuktighet",
        "Air pressure" to "Lufttrykk",
        "%d readings" to "%d målinger",
        "Copy as CSV" to "Kopier som CSV",
        "Copied as CSV" to "Kopiert som CSV",
        "Clear history" to "Tøm historikken",
        "History cleared" to "Historikken er tømt",
        "History" to "Historikk",
        "Ask for status every 15 minutes while this is open" to "Be om status hvert 15. minutt mens dette er åpent",
        "Block" to "Blokker",
        "Unblock" to "Opphev blokkering",
        "Blocked senders" to "Blokkerte avsendere",
        "Messages from these people are dropped and hidden, on every network." to
            "Meldinger fra disse personene forkastes og skjules, på alle nettverk.",
        "Nobody is blocked. To block someone, open a message of theirs and choose Block." to
            "Ingen er blokkert. For å blokkere noen, åpne en av meldingene deres og velg Blokker.",
        "Blocked. Unblock in Settings › Blocked senders." to "Blokkert. Opphev i Innstillinger › Blokkerte avsendere.",
        "Link previews and pictures" to "Forhåndsvisning av lenker og bilder",
        "Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this phone's internet address. Secure (https) links only." to
            "Viser tittel og bilde for nettlenker i meldinger, og bilder og GIF-er fra bildelenker. Krever internett; nettstedet ser internettadressen til denne telefonen. Bare sikre (https) lenker.",
        "Shows the title and picture for web links in messages, and pictures and GIFs from picture links. Needs the internet; the site sees this computer's internet address. Secure (https) links only." to
            "Viser tittel og bilde for nettlenker i meldinger, og bilder og GIF-er fra bildelenker. Krever internett; nettstedet ser internettadressen til denne datamaskinen. Bare sikre (https) lenker.",
        "Packet log" to "Pakkelogg",
        "Packet log (MeshCore)" to "Pakkelogg (MeshCore)",
        "Every packet your radio hears, live: type, route, repeaters and signal" to "Hver pakke radioen din hører, direkte: type, rute, repeatere og signal",
        "What your MeshCore radio hears on air" to "Hva MeshCore-radioen din hører i luften",
        "Record packets" to "Registrer pakker",
        "Keeps the last 500 on this phone while on. Messages stay encrypted; only the radio details show." to
            "Beholder de siste 500 på denne telefonen mens den er på. Meldinger forblir kryptert; bare radiodetaljene vises.",
        "Connect a MeshCore radio to see its packets." to "Koble til en MeshCore-radio for å se pakkene.",
        "%d packets" to "%d pakker",
        "Path" to "Rute",
        "Request" to "Forespørsel",
        "Response" to "Svar",
        "Direct message" to "Direktemelding",
        "Ack" to "Kvittering",
        "Channel message" to "Kanalmelding",
        "Channel data" to "Kanaldata",
        "Anonymous request" to "Anonym forespørsel",
        "Trace" to "Sporing",
        "Multipart" to "Flerdelt",
        "Control" to "Kontroll",
        "Raw" to "Rå",
        "Flood (region)" to "Flom (region)",
        "Direct (region)" to "Direkte (region)",
    )
}
