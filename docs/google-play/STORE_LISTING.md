# Store listing changes (0.22.3)

The repository holds only the en-US listing (`fastlane/metadata/android/en-US/`). It was corrected in place (3,987 of
4,000 characters). The Spanish and Norwegian listings exist only in Play Console, so this page gives replacement
sentences to paste over the matching text there. **Review the whole es/nb listing for any other claim that matches the
"Problem" column.**

## Claims corrected

| # | Old claim (en-US) | Problem | New wording |
|---|---|---|---|
| 1 | "Messages travel radio to radio and never pass through a server, unless you turn on MQTT or APRS over the internet." | Webhooks, IFTTT and other people's bridges also carry messages to servers; "never" is absolute | See privacy paragraph below |
| 2 | "No accounts, no ads, no tracking." | Correct, but analytics should also be named; coverage, bug and crash reports must be acknowledged | Privacy paragraph below |
| 3 | "Wardriving: … shared to a live public coverage map" | Implied sharing is automatic | "kept on your phone, with optional sharing to a public coverage map after you agree" |
| 4 | "One-tap check-in and SOS" | No delivery disclaimer. Play's misleading-claims policy covers emergency features | "SOS delivery is not guaranteed and does not contact emergency services" |
| 5 | "Airtime meter that warns before you pass your region's legal limit" | Implies legal compliance is guaranteed | "warns as you approach your region's duty-cycle limit (you remain responsible for operating lawfully)" |
| 6 | "A full edition that adds Reticulum … is on the project's GitHub releases page." | Store listing directing users to install an APK from outside Play | Removed. The listing now says "This edition covers Meshtastic and MeshCore." |

Unchanged but flagged for the developer:
- Short description and body use "Meshtastic" and "MeshCore" names; the listing already states non-affiliation. Check
  each project's trademark guidance. ⚠
- "replies from the notification or Android Auto": Android Auto messaging needs the app to pass Play's Android Auto
  review (the manifest declares `com.google.android.gms.car.application`). Confirm it is opted in, or remove the mention. ⚠
- Screenshots and feature graphic were not changed. Check that none show real people's names, call signs or locations
  without consent. ⚠

## Privacy paragraph: en-US (as committed)

> Everything is free: no paid tiers, no add-ons to unlock. No accounts, no ads, no analytics, no tracking. Messages travel
> radio to radio. They reach internet servers only through features you turn on, such as MQTT, APRS over the internet,
> webhooks and IFTTT automations, or a bridge someone else runs. Radio messages on public channels can be received by
> anyone in range. Coverage data, bug reports and crash reports are sent only if you choose to. The privacy policy
> explains each data flow.

## Spanish (es-ES / es-419) replacements

| # | Text |
|---|---|
| Privacy | Todo es gratis: sin niveles de pago ni complementos que desbloquear. Sin cuentas, sin anuncios, sin analíticas, sin seguimiento. Los mensajes van de radio a radio. Solo llegan a servidores de internet mediante funciones que tú activas, como MQTT, APRS por internet, automatizaciones con webhooks e IFTTT, o un puente que gestiona otra persona. Cualquiera dentro del alcance puede recibir los mensajes de radio de los canales públicos. Los datos de cobertura y los informes de errores y fallos solo se envían si tú lo eliges. La política de privacidad explica cada flujo de datos. |
| 3 | Wardriving: mapea hasta dónde llegan Meshtastic y MeshCore; los datos se quedan en tu teléfono y, si aceptas, puedes compartirlos con un mapa público de cobertura |
| 4 | Aviso de estado y SOS con un toque a través de tus radios, alertas de geocerca, previsión barométrica, manipulador Morse y puente de posición ATAK. La entrega del SOS no está garantizada y no contacta con los servicios de emergencia |
| 5 | Medidor de tiempo de emisión que avisa cuando te acercas al límite de ciclo de trabajo de tu región (sigues siendo responsable de operar de forma legal) |
| 6 | Esta edición incluye Meshtastic y MeshCore. |

## Norwegian Bokmål (nb-NO / no-NO) replacements

| # | Text |
|---|---|
| Privacy | Alt er gratis: ingen betalingsnivåer, ingen tillegg å låse opp. Ingen kontoer, ingen annonser, ingen analyse, ingen sporing. Meldinger går fra radio til radio. De når internettservere bare gjennom funksjoner du slår på, som MQTT, APRS over internett, automatiseringer med webhooks og IFTTT, eller en bro som noen andre driver. Radiomeldinger på offentlige kanaler kan mottas av alle innenfor rekkevidde. Dekningsdata, feilrapporter og krasjrapporter sendes bare hvis du velger det. Personvernerklæringen forklarer hver dataflyt. |
| 3 | Wardriving: kartlegg hvor Meshtastic og MeshCore når frem; dataene blir på telefonen, med valgfri deling til et offentlig dekningskart etter at du har sagt ja |
| 4 | Innsjekking og SOS med ett trykk via radioene dine, geogjerdevarsler, barometervarsel, morsenøkkel og ATAK-posisjonsbro. Levering av SOS er ikke garantert, og den kontakter ikke nødetatene |
| 5 | Sendetidsmåler som varsler når du nærmer deg regionens grense for driftssyklus (du er fortsatt ansvarlig for lovlig bruk) |
| 6 | Denne utgaven dekker Meshtastic og MeshCore. |

## Release notes (43)

en-US is committed in `fastlane/metadata/android/en-US/changelogs/43.txt` (447 characters).

- **es:** Nueva pantalla Privacidad y datos que muestra adónde va la información, con opciones para ubicación, compartir, vistas previas e informes de fallos. Los permisos se piden solo cuando una función los necesita. Consentimiento más claro para compartir la cobertura, con círculo de privacidad de casa. Denuncia y bloqueo de remitentes; condiciones antes del primer envío. Vista previa de fotos antes de enviarlas; la conversación en directo se detiene al salir. Notas sobre SOS y la ley de radio.
- **nb:** Ny skjerm for personvern og data viser hvor informasjonen går, med brytere for posisjon, deling, forhåndsvisninger og krasjrapporter. Tillatelser spørres om bare når en funksjon trenger dem. Tydeligere samtykke for deling av dekning, med hjemmesirkel for personvern. Rapporter og blokker avsendere; vilkår før første sending. Bilder forhåndsvises før sending; direkte tale stopper når du forlater appen. Merknader om SOS og radiolover.

(Both are under Play's 500-character limit.)
