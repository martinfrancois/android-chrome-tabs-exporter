package com.github.martinfrancois;

import com.google.common.base.Throwables;
import com.google.common.util.concurrent.Uninterruptibles;
import oshi.SystemInfo;
import oshi.software.os.OSProcess;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashSet;
import java.util.Scanner;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class AdbHandler implements AutoCloseable {
    /** What to check when the phone can't be reached; shared by the retry and the final connection error. */
    static final String CONNECTION_CHECKLIST = "Make sure your phone is plugged in and unlocked, USB debugging is enabled, you allowed USB debugging and the Chrome app is open.";

    private static final String PLATFORM_TOOLS_PREFIX = "https://dl.google.com/android/repository/platform-tools-latest-";
    private final ExportConsole console;
    private Path adbDirectory;
    private final File adbExecutable;
    private Process process;
    private boolean retry = false;

    public AdbHandler(ExportConsole console) {
        this.console = console;
        adbExecutable = downloadAdbExecutable();
        validateAdbExecutable();
    }

    private File downloadAdbExecutable() {
        Set<String> remaining = new HashSet<>(getAdbFileNames());
        String adbExecutableName = getAdbExecutableName();
        String adbDownloadUrl = getAdbDownloadUrl();
        File extractedAdb = null;

        try (InputStream in = URI.create(adbDownloadUrl).toURL().openStream();
             ZipInputStream zipInputStream = new ZipInputStream(in)) {
            adbDirectory = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "android-chrome-tabs-exporter-adb-");
            ZipEntry zipEntry;
            while ((zipEntry = zipInputStream.getNextEntry()) != null && !remaining.isEmpty()) {
                if (zipEntry.isDirectory()) {
                    continue;
                }
                String entryName = zipEntry.getName();
                String fileName = entryName.substring(entryName.lastIndexOf('/') + 1);
                if (remaining.remove(fileName)) {
                    Path target = adbDirectory.resolve(fileName);
                    Files.copy(zipInputStream, target, StandardCopyOption.REPLACE_EXISTING);
                    if (fileName.equals(adbExecutableName)) {
                        // fix permission issues when not running on Windows
                        if (!OperatingSystem.isWindows()) {
                            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(target);
                            perms.add(PosixFilePermission.OWNER_EXECUTE);
                            Files.setPosixFilePermissions(target, perms);
                        }
                        extractedAdb = target.toFile();
                    }
                }
            }
        } catch (IOException e) {
            // close() never runs when the constructor throws.
            if (adbDirectory != null) {
                deleteAdbExecutable();
            }
            throw new UncheckedIOException(e);
        }
        return remaining.isEmpty() ? extractedAdb : null;
    }

    private static Set<String> getAdbFileNames() {
        return OperatingSystem.isWindows()
                ? Set.of("adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll")
                : Set.of("adb");
    }

    private static String getAdbExecutableName() {
        return OperatingSystem.isWindows() ? "adb.exe" : "adb";
    }

    private static String getAdbDownloadUrl() {
        if (OperatingSystem.isWindows()) {
            return PLATFORM_TOOLS_PREFIX + "windows.zip";
        } else if (OperatingSystem.isMac()) {
            return PLATFORM_TOOLS_PREFIX + "darwin.zip";
        } else {
            return PLATFORM_TOOLS_PREFIX + "linux.zip";
        }
    }

    private static String readStream(InputStream inputStream) {
        try (Scanner scanner = new Scanner(inputStream, StandardCharsets.UTF_8)) {
            return scanner.useDelimiter("\\A").hasNext() ? scanner.next() : "";
        }
    }

    private void validateAdbExecutable() {
        if (adbExecutable == null || !adbExecutable.exists()) {
            console.error("Failed to download ADB executable.");
        }
    }

    /**
     * Forwards the port to the chrome devtools.
     * If the port is already in use, it will try the next port, until it finds one that is not in use.
     * @param adbPort the port to forward to the chrome devtools
     * @return the adb port that was forwarded to the chrome devtools
     */
    public String forwardPortToChromeDevtools(String adbPort) {
        // prevent running into the error "cannot bind listener: Address already in use"
        killAdbProcess();
        do {
            validatePort(adbPort);
            retry = false;
            try {
                process = new ProcessBuilder(adbExecutable.getAbsolutePath(), "forward", "tcp:" + adbPort, "localabstract:chrome_devtools_remote")
                        .redirectOutput(ProcessBuilder.Redirect.PIPE)
                        .redirectError(ProcessBuilder.Redirect.PIPE)
                        .start();

                String output = readStream(process.getInputStream());
                String error = readStream(process.getErrorStream());

                // Wait for the process to finish
                int exitCode = process.waitFor();

                if (error.contains("no devices/emulators found")) {
                    console.error("No android device found. " + CONNECTION_CHECKLIST + " If it is still not found, unplug the cable and plug it in again, or try another USB port or another USB cable. Retrying in 3 seconds...");
                    retry();
                } else if (error.contains("cannot bind listener: Address already in use")) {
                    String nextPort = String.valueOf(Integer.parseInt(adbPort) + 1);
                    console.progress("Port " + adbPort + " is already in use, trying port " + nextPort + "...");
                    adbPort = nextPort;
                    retry(0);
                } else if (error.contains("device unauthorized")) {
                    console.error("Please accept the USB debugging prompt on your phone to continue. Retrying in 3 seconds...");
                    retry();
                } else if (!((adbPort.equals(output.trim()) || output.isBlank()) && exitCode == 0)) {
                    console.error("adb command did not behave as expected, resulted in:\n" + "Output: " + output + "\nError: " + error + "\nExit code: " + exitCode);
                }
            } catch (IOException | InterruptedException e) {
                throw new RuntimeException(e);
            }
        } while (retry);
        return adbPort;
    }

    private static void validatePort(String portString) {
        int port = Integer.parseInt(portString);
        if (port < 0 || port > 0xFFFF) {
            throw new IllegalArgumentException("port out of range:" + port);
        }
    }

    private void retry(int timeMilliseconds) throws InterruptedException {
        stopProcess();
        retry = true;
        Thread.sleep(timeMilliseconds);
    }

    private void retry() throws InterruptedException {
        retry(3000);
    }

    /**
     * Synchronous, will wait for 30 seconds for adb to be killed,
     * and otherwise will log an error and exit.
     * When there is no such process, it will do nothing.
     */
    private void killAdbProcess() {
        SystemInfo systemInfo = new SystemInfo();
        var os = systemInfo.getOperatingSystem();
        // oshi strips the .exe extension on Windows, so the process name is "adb" on every OS.
        for (OSProcess process : os.getProcesses()) {
            if ("adb".equals(process.getName())) {
                console.progress("Found running adb process, terminating the process...");
                ProcessHandle.of(process.getProcessID()).ifPresent(procHandle -> {
                    if (terminate(procHandle)) {
                        console.progress("Running adb process was successfully terminated");
                    }
                });
                return;
            }
        }
    }

    private boolean terminate(ProcessHandle adbProcess) {
        adbProcess.destroy();
        try {
            adbProcess.onExit().get(30, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException | ExecutionException e) {
            console.error("Unexpected error when attempting to terminate adb: " + Throwables.getStackTraceAsString(e));
        } catch (TimeoutException e) {
            console.error("Failed to terminate adb process within 30 seconds.");
        }
        return false;
    }

    public void close() {
        stopProcess();
        stopExtractedAdbServer();
        deleteAdbExecutable();
    }

    private void stopProcess() {
        if (process != null) {
            process.destroy();
            process = null;
        }
    }

    /**
     * The first adb command starts a server that keeps running from the extracted executable.
     * Windows can't delete the files of a running program, so it has to end first.
     */
    private void stopExtractedAdbServer() {
        if (adbExecutable != null) {
            ProcessHandle.allProcesses().filter(this::runsExtractedAdb).forEach(this::terminate);
        }
    }

    private boolean runsExtractedAdb(ProcessHandle candidate) {
        String command = candidate.info().command().orElse("");
        try {
            return command.endsWith(adbExecutable.getName()) && Files.isSameFile(Path.of(command), adbExecutable.toPath());
        } catch (IOException e) {
            return false;
        }
    }

    private void deleteAdbExecutable() {
        if (adbDirectory == null || !Files.exists(adbDirectory)) {
            console.error("Failed to delete ADB executable.");
            return;
        }
        // Windows holds on to the files of a program for a moment after it ended.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!deleteAdbDirectory()) {
            if (System.nanoTime() > deadline) {
                console.error("Failed to delete ADB executable.");
                return;
            }
            Uninterruptibles.sleepUninterruptibly(100, TimeUnit.MILLISECONDS);
        }
    }

    private boolean deleteAdbDirectory() {
        try (var entries = Files.list(adbDirectory)) {
            for (Path entry : entries.toList()) {
                Files.deleteIfExists(entry);
            }
            Files.deleteIfExists(adbDirectory);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
