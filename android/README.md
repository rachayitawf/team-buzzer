# Team Buzzer for Android

Works with no Wi-Fi, no mobile data and no accounts. Phones talk by Bluetooth broadcast, so everyone must be in the same room.
Needs Android 8 or later. iPhones cannot install it.

## Install
Send `Team-Buzzer.apk` to everyone, open it on the phone, and allow installing from that app when Android asks.

## Play
1. Everyone opens the app, taps **Allow**, and turns Bluetooth on. Android 11 and older also need Location switched on.
2. The host types their name and taps **Host a new game**.
3. Players type their name and tap the host's game.
4. The host reads the question and taps **Open buzzers**. All phones turn red together about a second later.
5. The order appears about a second after the first buzz. "Very close" means a gap too small for Bluetooth to be sure of.

Keep the app on screen while playing.

## Build
`gradle assembleRelease` with the Android SDK. Keep `signing.jks`: updates must be signed with the same key.
`test/RadioSim.java` simulates 40 phones on a crowded channel.
