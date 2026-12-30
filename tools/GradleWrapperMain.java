package org.gradle.wrapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Small self-contained bootstrapper used when the official wrapper JAR is unavailable. */
public final class GradleWrapperMain {
    private GradleWrapperMain() {}

    public static void main(String[] args) throws Exception {
        Path projectDir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        Path propertiesFile = projectDir.resolve("gradle/wrapper/gradle-wrapper.properties");
        if (!Files.isRegularFile(propertiesFile)) {
            throw new IllegalStateException("Missing " + propertiesFile);
        }

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(propertiesFile)) {
            properties.load(input);
        }
        String distributionUrl = properties.getProperty("distributionUrl");
        if (distributionUrl == null || distributionUrl.trim().isEmpty()) {
            throw new IllegalStateException("distributionUrl is not configured");
        }
        distributionUrl = distributionUrl.replace("\\:", ":");
        String archiveName = distributionUrl.substring(distributionUrl.lastIndexOf('/') + 1);
        String distributionName = archiveName.replaceFirst("-(bin|all)\\.zip$", "");

        Path cacheRoot = Paths.get(System.getProperty("user.home"), ".gradle", "pulse-wrapper");
        Path distributionDir = cacheRoot.resolve(distributionName);
        Path gradleExecutable = distributionDir.resolve("bin").resolve(isWindows() ? "gradle.bat" : "gradle");
        if (!Files.isRegularFile(gradleExecutable)) {
            Files.createDirectories(cacheRoot);
            Path archive = cacheRoot.resolve(archiveName);
            System.out.println("Downloading Gradle from the official Gradle distribution service...");
            download(distributionUrl, archive);
            System.out.println("Extracting " + archiveName + "...");
            unzipSafely(archive, cacheRoot);
            Files.deleteIfExists(archive);
        }
        if (!Files.isRegularFile(gradleExecutable)) {
            throw new IllegalStateException("Gradle distribution was extracted, but executable was not found: " + gradleExecutable);
        }
        if (!isWindows()) gradleExecutable.toFile().setExecutable(true);

        List<String> command = new ArrayList<>();
        if (isWindows()) {
            StringBuilder commandLine = new StringBuilder("\"").append(gradleExecutable).append("\"");
            for (String arg : args) {
                commandLine.append(' ').append('"').append(arg.replace("\"", "\\\"")).append('"');
            }
            command.add("cmd.exe");
            command.add("/d");
            command.add("/s");
            command.add("/c");
            command.add(commandLine.toString());
        } else {
            command.add(gradleExecutable.toString());
            for (String arg : args) command.add(arg);
        }
        Process process = new ProcessBuilder(command).directory(projectDir.toFile()).inheritIO().start();
        System.exit(process.waitFor());
    }

    private static void download(String address, Path target) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "PulseMessenger-GradleBootstrap/1.0");
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) {
            throw new IOException("Could not download Gradle distribution; HTTP " + status);
        }
        try (InputStream input = connection.getInputStream()) {
            Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            connection.disconnect();
        }
    }

    private static void unzipSafely(Path archive, Path destination) throws IOException {
        Path normalizedDestination = destination.toAbsolutePath().normalize();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                Path output = normalizedDestination.resolve(entry.getName()).normalize();
                if (!output.startsWith(normalizedDestination)) {
                    throw new IOException("Unsafe path in Gradle archive: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                } else {
                    Files.createDirectories(output.getParent());
                    try (java.io.OutputStream out = Files.newOutputStream(output)) {
                        int count;
                        while ((count = zip.read(buffer)) != -1) out.write(buffer, 0, count);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
