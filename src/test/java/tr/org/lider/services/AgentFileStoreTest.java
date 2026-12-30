package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentFileStoreTest {

	private static final long MAX = 1024;

	@TempDir
	Path temp;

	private AgentFileStore store() throws IOException {
		return new AgentFileStore(temp.resolve("lider-agent-files").toString());
	}

	static String md5(byte[] data) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(data));
	}

	private static String permissions(Path path) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
	}

	private long filesIn(Path directory) throws IOException {
		try (Stream<Path> files = Files.walk(directory)) {
			return files.filter(Files::isRegularFile).count();
		}
	}

	@Test
	void directory_isForLiderOnly() throws Exception {
		store();

		assertEquals("rwx------", permissions(temp.resolve("lider-agent-files")));
	}

	@Test
	void result_isStoredForLiderOnly_andTakenOnce() throws Exception {
		AgentFileStore store = store();
		byte[] data = "kurulu paketler".getBytes(StandardCharsets.UTF_8);

		store.saveResult("ahenk-1", md5(data), new ByteArrayInputStream(data), MAX);

		assertEquals("rw-------", permissions(temp.resolve("lider-agent-files/ahenk-1/" + md5(data))));
		assertArrayEquals(data, store.takeResult("ahenk-1", md5(data)).orElseThrow());
		assertFalse(store.takeResult("ahenk-1", md5(data)).isPresent());
	}

	@Test
	void resultOfOneAgent_isNotGivenForAnother() throws Exception {
		AgentFileStore store = store();
		byte[] data = "servisler".getBytes(StandardCharsets.UTF_8);

		store.saveResult("ahenk-1", md5(data), new ByteArrayInputStream(data), MAX);

		assertFalse(store.takeResult("ahenk-2", md5(data)).isPresent());
	}

	@Test
	void resultWithOtherContent_isRefused_andNotKept() throws Exception {
		AgentFileStore store = store();
		byte[] data = "servisler".getBytes(StandardCharsets.UTF_8);

		assertThrows(AgentFileStore.ChecksumMismatchException.class,
				() -> store.saveResult("ahenk-1", md5("başka".getBytes(StandardCharsets.UTF_8)),
						new ByteArrayInputStream(data), MAX));
		assertEquals(0, filesIn(temp.resolve("lider-agent-files")));
	}

	@Test
	void tooLargeResult_isRefused_andNotKept() throws Exception {
		AgentFileStore store = store();
		byte[] data = new byte[(int) MAX + 1];

		assertThrows(AgentFileStore.TooLargeException.class,
				() -> store.saveResult("ahenk-1", md5(data), new ByteArrayInputStream(data), MAX));
		assertEquals(0, filesIn(temp.resolve("lider-agent-files")));
	}

	@Test
	void resultOfMaximumSize_isAccepted() throws Exception {
		AgentFileStore store = store();
		byte[] data = new byte[(int) MAX];

		store.saveResult("ahenk-1", md5(data), new ByteArrayInputStream(data), MAX);

		assertArrayEquals(data, store.takeResult("ahenk-1", md5(data)).orElseThrow());
	}

	@ParameterizedTest
	@ValueSource(strings = { "", ".", "..", "../ahenk", "a/b", "a\\b", "ahenk 1", "lider" })
	void unsafeAgent_isRefused(String agent) throws Exception {
		AgentFileStore store = store();
		byte[] data = "x".getBytes(StandardCharsets.UTF_8);

		assertThrows(IllegalArgumentException.class,
				() -> store.saveResult(agent, md5(data), new ByteArrayInputStream(data), MAX));
		assertThrows(IllegalArgumentException.class, () -> store.takeResult(agent, md5(data)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "../../etc/passwd", "D41D8CD98F00B204E9800998ECF8427E", "d41d8cd98f00b204e9800998ecf8427" })
	void unsafeDigest_isRefused(String digest) throws Exception {
		AgentFileStore store = store();

		assertThrows(IllegalArgumentException.class,
				() -> store.saveResult("ahenk-1", digest, new ByteArrayInputStream(new byte[0]), MAX));
		assertThrows(IllegalArgumentException.class, () -> store.shared(digest));
	}

	@Test
	void sharedFile_staysForEveryAgent() throws Exception {
		AgentFileStore store = store();
		byte[] data = "paylaşılan dosya".getBytes(StandardCharsets.UTF_8);

		String digest = store.saveShared(data);

		assertEquals(md5(data), digest);
		assertArrayEquals(data, Files.readAllBytes(store.shared(digest).orElseThrow()));
		assertArrayEquals(data, Files.readAllBytes(store.shared(digest).orElseThrow()));
		assertEquals("rw-------", permissions(store.shared(digest).orElseThrow()));
	}

	@Test
	void missingSharedFile_isNotFound() throws Exception {
		assertFalse(store().shared(md5(new byte[] { 1 })).isPresent());
	}
}
