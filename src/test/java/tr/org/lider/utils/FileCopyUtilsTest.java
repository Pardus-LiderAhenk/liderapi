package tr.org.lider.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * The tests that need an SFTP server run when LIDER_SFTP_TEST_HOST is set:
 * LIDER_SFTP_TEST_PORT, LIDER_SFTP_TEST_USER, LIDER_SFTP_TEST_PASSWORD_FILE (a
 * file holding the password, so that it is in no environment) and
 * LIDER_SFTP_TEST_DIR (a directory the user can write) give the rest.
 */
class FileCopyUtilsTest {

    private static final String REMOTE = "/agent-files/pardus/d41d8cd98f00b204e9800998ecf8427e";

    private static final String SFTP_HOST = System.getenv("LIDER_SFTP_TEST_HOST");

    private final List<Path> directories = new ArrayList<>();

    @TempDir
    Path localDir;

    /**
     * copyFile stands in for rsync: it records the directory it is given,
     * checks its permissions and leaves a file in it.
     */
    private FileCopyUtils utilsThat(boolean fails) throws Exception {
        FileCopyUtils utils = spy(new FileCopyUtils());
        doAnswer(invocation -> {
            Path directory = Paths.get((String) invocation.getArgument(5));
            directories.add(directory);
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)));
            Files.write(directory.resolve("d41d8cd98f00b204e9800998ecf8427e"), "veri".getBytes());
            if (fails) {
                throw new IOException("rsync failed");
            }
            return "veri".getBytes();
        }).when(utils).copyFile(eq("fs"), eq(22), eq("lider"), eq("secret"), eq(REMOTE), any());
        return utils;
    }

    @Test
    void fetch_usesPrivateDirectoryAndCleansUp() throws Exception {
        byte[] data = utilsThat(false).fetchFile("fs", 22, "lider", "secret", REMOTE);

        assertArrayEquals("veri".getBytes(), data);
        assertEquals(1, directories.size());
        assertTrue(directories.get(0).getFileName().toString().startsWith("lider-"));
        assertFalse(Files.exists(directories.get(0)));
    }

    @Test
    void fetch_cleansUpWhenCopyFails() throws Exception {
        FileCopyUtils utils = utilsThat(true);

        assertThrows(IOException.class, () -> utils.fetchFile("fs", 22, "lider", "secret", REMOTE));

        assertFalse(Files.exists(directories.get(0)));
    }

    @Test
    void fetch_usesNewDirectoryEachTime() throws Exception {
        FileCopyUtils utils = utilsThat(false);

        utils.fetchFile("fs", 22, "lider", "secret", REMOTE);
        utils.fetchFile("fs", 22, "lider", "secret", REMOTE);

        assertNotEquals(directories.get(0), directories.get(1));
    }

    @Test
    void fetch_returnsNullWhenFileIsMissing() throws Exception {
        FileCopyUtils utils = spy(new FileCopyUtils());
        doAnswer(invocation -> {
            directories.add(Paths.get((String) invocation.getArgument(5)));
            return null;
        }).when(utils).copyFile(any(), any(), any(), any(), any(), any());

        assertNull(utils.fetchFile("fs", 22, "lider", "secret", REMOTE));
        assertFalse(Files.exists(directories.get(0)));
    }

    @Test
    void sendFile_whenServerCannotBeReached_throwsIOException() throws Exception {
        int port = closedPort();
        assertTimeoutPreemptively(Duration.ofSeconds(35), () -> {
            assertThrows(IOException.class, () -> new FileCopyUtils().sendFile("127.0.0.1", port, "lider",
                    "marker-password", "data".getBytes(StandardCharsets.UTF_8), "/agent-files/lider/"));
        });
    }

    @Test
    void copyFile_whenServerCannotBeReached_returnsNull() throws Exception {
        int port = closedPort();
        assertTimeoutPreemptively(Duration.ofSeconds(35), () -> {
            assertNull(new FileCopyUtils().copyFile("127.0.0.1", port, "lider", "marker-password",
                    "/agent-files/ahenk/0123456789abcdef0123456789abcdef", localDir.toString()));
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LIDER_SFTP_TEST_HOST", matches = ".+")
    void sendFile_thenCopyFile_returnsSameBytes_andPasswordIsNeverInProcessList() throws Exception {
        byte[] data = new byte[20 * 1024 * 1024];
        new Random(14).nextBytes(data);
        String destPath = sftpDir() + "/" + UUID.randomUUID() + "/lider/";

        AtomicBoolean running = new AtomicBoolean(true);
        AtomicInteger hits = new AtomicInteger();
        AtomicInteger scans = new AtomicInteger();
        Thread watcher = new Thread(() -> {
            byte[] password = sftpPassword().getBytes(StandardCharsets.UTF_8);
            while (running.get()) {
                hits.addAndGet(processesWithBytes(password));
                scans.incrementAndGet();
            }
        });
        watcher.start();
        String remotePath;
        byte[] copied;
        try {
            remotePath = new FileCopyUtils().sendFile(SFTP_HOST, sftpPort(), sftpUser(), sftpPassword(), data,
                    destPath);
            copied = new FileCopyUtils().copyFile(SFTP_HOST, sftpPort(), sftpUser(), sftpPassword(), remotePath,
                    localDir.resolve("copied").toString());
        } finally {
            running.set(false);
            watcher.join();
        }

        assertEquals(destPath + md5(data), remotePath);
        assertArrayEquals(data, copied);
        assertTrue(scans.get() > 0);
        assertEquals(0, hits.get(), "the password was seen in the command line of a process");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LIDER_SFTP_TEST_HOST", matches = ".+")
    void sendFile_withWrongPassword_throwsIOException() {
        assertThrows(IOException.class, () -> new FileCopyUtils().sendFile(SFTP_HOST, sftpPort(), sftpUser(),
                "wrong-" + sftpPassword(), "data".getBytes(StandardCharsets.UTF_8), sftpDir() + "/lider/"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LIDER_SFTP_TEST_HOST", matches = ".+")
    void copyFile_ofMissingFile_returnsNull() throws Exception {
        assertNull(new FileCopyUtils().copyFile(SFTP_HOST, sftpPort(), sftpUser(), sftpPassword(),
                sftpDir() + "/ahenk/0123456789abcdef0123456789abcdef", localDir.toString()));
    }

    @Test
    void password_isTriedOnce_soThatAWrongPasswordDoesNotUseUpTheServersAttempts() {
        FileCopyUtils.PasswordUserInfo info = new FileCopyUtils.PasswordUserInfo("marker-password");

        assertTrue(info.promptPassword("Password for lider@fs"));
        assertEquals("marker-password", info.getPassword());
        assertFalse(info.promptPassword("Password for lider@fs"));
        assertArrayEquals(new String[] { "marker-password" },
                info.promptKeyboardInteractive("lider@fs", "", "", new String[] { "Password: " }, new boolean[] { false }));
        assertNull(info.promptKeyboardInteractive("lider@fs", "", "", new String[] { "Password: " },
                new boolean[] { false }));
    }

    @Test
    void keyboardInteractive_answersOnlyAHiddenPasswordPrompt() {
        FileCopyUtils.PasswordUserInfo info = new FileCopyUtils.PasswordUserInfo("marker-password");

        assertNull(info.promptKeyboardInteractive("lider@fs", "", "", new String[] { "Code: " }, new boolean[] { true }));
        assertNull(info.promptKeyboardInteractive("lider@fs", "", "", new String[] { "A: ", "B: " },
                new boolean[] { false, false }));
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /** Number of processes whose command line or environment holds the bytes. */
    private static int processesWithBytes(byte[] needle) {
        int found = 0;
        try (var entries = Files.list(Path.of("/proc"))) {
            for (Path entry : (Iterable<Path>) entries::iterator) {
                if (!entry.getFileName().toString().chars().allMatch(Character::isDigit)) {
                    continue;
                }
                for (String name : new String[] { "cmdline", "environ" }) {
                    try {
                        if (contains(Files.readAllBytes(entry.resolve(name)), needle)) {
                            found++;
                        }
                    } catch (IOException e) {
                        // the process ended or belongs to another user
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return found;
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer: for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static String md5(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(data));
    }

    private static int sftpPort() {
        return Integer.parseInt(System.getenv().getOrDefault("LIDER_SFTP_TEST_PORT", "22"));
    }

    private static String sftpUser() {
        return System.getenv("LIDER_SFTP_TEST_USER");
    }

    private static String sftpPassword() {
        try {
            return Files.readString(Path.of(System.getenv("LIDER_SFTP_TEST_PASSWORD_FILE"))).strip();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sftpDir() {
        return System.getenv("LIDER_SFTP_TEST_DIR");
    }
}
