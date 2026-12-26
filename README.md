# Team buzzer

Everyone gets a big red button on their phone. The host sees the exact order they pressed it.
It runs on the host's computer over Wi-Fi. No internet, accounts or phone installs.

## Before the game
1. Connect the host computer and all phones to the same Wi-Fi. The router does not need internet.
   For 30-40 phones use a real router: phone hotspots usually allow only about 5-10 devices.
   Guest and some office Wi-Fi networks stop devices from reaching each other, so test with one phone first.
2. Open **Team Buzzer** on the host computer. A small window opens (keep it open) and then the browser.
   - Windows: if "Windows protected your PC" appears, choose More info > Run anyway.
     When the firewall asks, choose **Allow access**, or phones cannot connect.
   - Mac: if it is blocked, go to System Settings > Privacy & Security > Open Anyway.
     Allow incoming connections and local network access if asked.
3. Click **Host a new game**. Everyone scans the QR code and types their name.
   If a phone warns that the Wi-Fi has no internet, choose to stay connected.

## Playing
1. Read the question, then click **Open buzzers**.
2. The list shows who was first and how far behind everyone else was.
3. Click **Clear and start next round** for the next question, or **Lock buzzers** while you read it.

Players can also press the space bar on a laptop.

## Online version
Hosted on Render, the same app works on iPhone and Android over mobile data: build `npm ci --omit=dev`, start `npm start`.
Games live in memory, so run a single instance. `android/` holds a separate Bluetooth app for offline games.

## From source
Needs Node 20 or later: `npm install`, then `npm start`. `npm test` checks the order with 100 simulated players.
`npm run build` makes the stand-alone programs in `dist/`.
