# android-chrome-tabs-exporter

Exports every open tab of Chrome on an Android phone into an Excel file, over USB.

## What it does

A small JavaFX desktop app with one button. When you click "Export Android Tabs" it:

1. Downloads Google's `platform-tools` archive for your operating system from
   `https://dl.google.com/android/repository/platform-tools-latest-<linux|darwin|windows>.zip`
   and unpacks `adb` (along with `AdbWinApi.dll` and `AdbWinUsbApi.dll` on Windows) into
   a directory of its own under the temporary directory.
2. Ends the first process named `adb` it finds running on the computer, so the port
   forward does not fail with "Address already in use".
3. Runs `adb forward tcp:50000 localabstract:chrome_devtools_remote`. If port 50000 is
   taken it moves to 50001, then 50002, and so on.
4. Requests `http://localhost:<port>/json/list`, the DevTools endpoint on which Chrome
   lists its open pages.
5. Keeps the `title` and `url` of every entry. It unescapes HTML entities in the title,
   strips a leading `www.` after `http://` or `https://`, drops entries whose title and
   URL are both blank, and collapses entries with the same URL into one row. The first
   title seen for a URL is the one written.
6. Writes `<yyyy-MM-dd> Android Tabs.xlsx` into the directory you chose, rows sorted by
   URL, and opens that directory in your file manager. If that file already exists, for
   example from another phone, it writes `<yyyy-MM-dd> Android Tabs (2).xlsx` and so on
   instead, and the console line names the file it wrote.
7. Stops the `adb` server it started and deletes the directory and files it extracted.

## Requirements

- Network access on every run, for the `platform-tools` download.
- An Android phone with Chrome, a USB cable, and USB debugging enabled on the phone.
- Java 21 or newer, only for the ZIP archive and source builds. The installers bring
  their own Java runtime.

CI runs the build and full test suite on Linux. On Windows and macOS (Apple silicon
and Intel), CI also tests the `adb` download and launch and checks that the installed
application starts.

## Install

Every release on the releases page has an installer for each platform. Each one bundles a
Java runtime, so no Java installation is needed:

| Platform | File |
| --- | --- |
| Windows (x64) | `android-chrome-tabs-exporter-windows-x64.msi` |
| macOS on Apple silicon | `android-chrome-tabs-exporter-macos-arm64.dmg` |
| macOS on Intel | `android-chrome-tabs-exporter-macos-x64.dmg` |
| Debian, Ubuntu (amd64) | `android-chrome-tabs-exporter-linux-amd64.deb` |
| Fedora, RHEL (x86_64) | `android-chrome-tabs-exporter-linux-x86_64.rpm` |
| Arch Linux (x86_64) | `android-chrome-tabs-exporter-arch-x86_64.pkg.tar.zst` |

CI installs each one on a fresh runner or container and checks that the application
window opens.

The installers are not signed. Windows SmartScreen warns about an unknown publisher; click
"More info", then "Run anyway". macOS refuses to open the app the first time; open System
Settings, then Privacy & Security, and click "Open Anyway". On Linux, install the file
with the package manager, for example `sudo apt install ./android-chrome-tabs-exporter-linux-amd64.deb`,
`sudo dnf install ./android-chrome-tabs-exporter-linux-x86_64.rpm` or
`sudo pacman -U android-chrome-tabs-exporter-arch-x86_64.pkg.tar.zst`. The Linux packages
install into `/opt/android-chrome-tabs-exporter` and add a menu entry.

To build an installer for the system you are on:

```bash
./gradlew jpackage -PinstallerType=deb   # or rpm, msi, dmg, app-image
```

It lands in `build/jpackage/<type>/`. The `.deb` needs `dpkg-deb` and `fakeroot`, the
`.rpm` needs `rpmbuild`, and the `.msi` needs WiX Toolset 3. The Arch package is built
from the app image with `packaging/arch/PKGBUILD`, as `.github/workflows/installers.yml`
shows.

### ZIP archive

Either download `android-chrome-tabs-exporter-linux.zip` from the latest entry on the
releases page, or build it:

```bash
./gradlew distZip
```

The archive lands in `build/distributions/android-chrome-tabs-exporter-linux.zip`.
Extract the whole archive. Its launcher loads the bundled JavaFX modules from
`modules/` and the application from `lib/`; keep those directories together.
Java 21 or newer must be on PATH, or set `JAVA_HOME` to its installation directory.

For a source build on Windows or macOS, run `gradlew.bat installDist` or
`./gradlew installDist` on that operating system. Gradle resolves its native JavaFX
libraries. From `build/install/android-chrome-tabs-exporter`, run:

```text
java --module-path modules --add-modules javafx.controls --enable-native-access=javafx.graphics,ALL-UNNAMED -jar lib/android-chrome-tabs-exporter.jar
```

These source-build paths are not covered by CI. The Linux release archive does not
contain the native libraries for Windows or macOS.

## Phone setup

1. Open Settings, then About phone, and tap "Build number" seven times. This unlocks
   Developer options.
2. Open Settings, then System, then Developer options, and switch on "USB debugging".
   The menu names differ a little between phone makers.
3. Connect the phone with a USB cable, unlock it, and open Chrome.
4. When the phone shows "Allow USB debugging?", tap Allow. Until you do, the app prints
   "Please accept the USB debugging prompt on your phone" and retries every 3 seconds.

## Usage

```bash
./android-chrome-tabs-exporter-linux/bin/android-chrome-tabs-exporter
```

In the window that opens, click "Choose Directory", pick where the Excel file should go,
then click "Export Android Tabs". The console below the button shows when the app
downloads ADB, finds your phone, connects to Chrome, reads the tabs and writes the
Excel file. If Chrome returns an HTTP error, the export stops without creating a file.
Messages you may see:

- "No android device found." The phone is not connected, not unlocked, or USB debugging
  is off. The message also suggests opening Chrome, replugging the cable, and trying
  another USB port or cable. The app retries every 3 seconds until a device shows up.
- "Your phone is still connecting (adb reports it as offline)." adb can see the phone but
  the connection to it is not ready yet, for example right after the app restarted the adb
  server. Keep the phone plugged in and unlocked; the app retries every 3 seconds until the
  phone is ready.
- "Failed to connect to the phone." The port forward worked but nothing answered on the
  DevTools endpoint. Open Chrome on the phone and try again.
- "adb command did not behave as expected." adb failed in a way the app does not
  recognise. Its output, which can be empty, and its exit code are in the text area.

On Linux without `gsettings` on PATH, the app starts with the light theme. The theme
button still works, and a saved theme choice takes precedence over automatic detection.

## Output

One sheet named "Tabs" with two columns, a sky blue header row, and an autofilter over
every row. For the synthetic input in `examples/tabs.json` the file contains:

| Title                          | URL                                                         |
| ------------------------------ | ----------------------------------------------------------- |
| Recipe: Café au lait           | http://recipes.example.net/cafe-au-lait                     |
| Docs & Guides · Getting started | https://docs.example.org/getting-started?lang=en&section=2 |
| Example Domain                 | https://example.com/                                        |
| Tickets 2026 <early bird>      | https://shop.example.com/tickets/2026                       |

Six entries went in: one was blank and two shared the URL `https://www.example.com/`, so
four rows come out, with `www.` removed and `&amp;`, `&middot;`, `&eacute;`, `&lt;` and
`&gt;` in the titles decoded.

## Example without a phone

`examples/tabs.json` is an invented `/json/list` response in the shape Chrome returns.
The test `ExampleExportTest` pushes it through the same parse, deduplicate and write steps
the app uses and leaves the workbook in `build/examples/tabs.xlsx`:

```bash
./gradlew test --tests 'com.github.martinfrancois.ExampleExportTest'
```

The test asserts the four rows shown above.

## Supported Chrome versions

The code has no version check. It connects to the abstract socket
`chrome_devtools_remote` on the phone and parses whatever `/json/list` returns as a JSON
array of objects with `title` and `url` fields. Any Chrome for Android that exposes that
socket and answers that endpoint works; the entries' `type` field is ignored, so every
target Chrome lists ends up in the file. Browsers that use another socket name, for
example WebView-based ones (`webview_devtools_remote_<pid>`), are out of reach without
changing the socket name in `AdbHandler`.

## Limitations

- The app ends the first process named `adb` it finds before forwarding, which may be an
  adb server started by Android Studio or a terminal.
- `platform-tools` is downloaded again on every export. Without network access the
  download throws and the export ends with a stack trace in the text area.
- While no device is attached the app retries without limit. Close the window to stop.
- URLs are compared case-sensitively, so `https://Example.com` and `https://example.com`
  produce two rows.
- Only title and URL are exported. Nothing else from the DevTools listing is kept.
- The release archive bundles Linux JavaFX libraries and supports Linux only. Build from
  source on another operating system; those builds have not been verified.

## Development

```bash
./gradlew build
```

This compiles, runs the tests and enforces a line coverage gate of 80%. The adb tests
download the real `platform-tools` archive and execute the real `adb` binary, so they need
network access. The UI tests run the real JavaFX toolkit headlessly through Monocle and
need no display.

CI also launches the release ZIP under Xvfb, checks that the application window opens
without the unsupported JavaFX configuration warning, and stops it with SIGTERM.
To run that check locally, install Xvfb, xauth, x11-utils, GTK 3, at-spi2-core and dbus-daemon, then run:

```bash
./gradlew distZip
dbus-run-session -- xvfb-run -a python3 scripts/smoke_distribution.py build/distributions/android-chrome-tabs-exporter-linux.zip
```

An unavailable display exits with status 2; packaging or startup failures exit with
status 1. The smoke test does not connect a phone or perform an export.

## License

MIT, see `LICENSE`. The bundled Material Symbols font is Apache 2.0, see `NOTICE.md`.
Both JARs include these notices and the Apache license text under
`META-INF/android-chrome-tabs-exporter/`.
The distribution also includes `LICENSE`, `NOTICE.md` and `licenses/Apache-2.0.txt`.
