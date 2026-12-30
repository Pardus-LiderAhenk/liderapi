package tr.org.lider.services;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Files agents copy with a file token instead of the file server account, in
 * a directory only Lider can open: results agents send, under
 * {@code <dir>/<agent uid>/<md5>}, read once and removed, and files tasks give
 * to agents, under {@code <dir>/lider/<md5>}.
 */
@Service
public class AgentFileStore {

	/** directory of the files tasks give to agents; no agent uid can be this */
	static final String SHARED = "lider";

	private static final Pattern MD5 = Pattern.compile("[0-9a-f]{32}");
	private static final Pattern AGENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@-]{0,254}");
	private static final Set<PosixFilePermission> DIRECTORY = PosixFilePermissions.fromString("rwx------");
	private static final Set<PosixFilePermission> FILE = PosixFilePermissions.fromString("rw-------");

	private final Path root;

	public AgentFileStore(@Value("${lider.agent-file.dir:${java.io.tmpdir}/lider-agent-files}") String directory)
			throws IOException {
		this.root = Paths.get(directory).toAbsolutePath().normalize();
		createDirectory(root);
	}

	/**
	 * Writes a result the agent sends; it is kept only when its content has
	 * this MD5 digest and is not larger than maxSize bytes.
	 */
	public void saveResult(String agentUid, String md5, InputStream in, long maxSize) throws IOException {
		Path directory = agentDirectory(agentUid);
		checkDigest(md5);
		createDirectory(directory);
		Path part = Files.createTempFile(directory, ".", ".part",
				PosixFilePermissions.asFileAttribute(FILE));
		try {
			MessageDigest digest = md5Digest();
			long size = 0;
			byte[] buffer = new byte[64 * 1024];
			try (OutputStream out = Files.newOutputStream(part)) {
				int read;
				while ((read = in.read(buffer)) != -1) {
					size += read;
					if (size > maxSize) {
						throw new TooLargeException(maxSize);
					}
					digest.update(buffer, 0, read);
					out.write(buffer, 0, read);
				}
			}
			if (!HexFormat.of().formatHex(digest.digest()).equals(md5)) {
				throw new ChecksumMismatchException(md5);
			}
			Files.move(part, directory.resolve(md5), StandardCopyOption.ATOMIC_MOVE,
					StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(part);
		}
	}

	/** Content of a result the agent sent, removed once read. */
	public Optional<byte[]> takeResult(String agentUid, String md5) throws IOException {
		Path file = agentDirectory(agentUid).resolve(checkDigest(md5));
		try {
			byte[] data = Files.readAllBytes(file);
			Files.deleteIfExists(file);
			return Optional.of(data);
		} catch (NoSuchFileException e) {
			return Optional.empty();
		}
	}

	/** Keeps a file a task gives to agents; returns its MD5 digest. */
	public String saveShared(byte[] data) throws IOException {
		String md5 = HexFormat.of().formatHex(md5Digest().digest(data));
		Path directory = root.resolve(SHARED);
		createDirectory(directory);
		Path part = Files.createTempFile(directory, ".", ".part", PosixFilePermissions.asFileAttribute(FILE));
		try {
			Files.write(part, data);
			Files.move(part, directory.resolve(md5), StandardCopyOption.ATOMIC_MOVE,
					StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(part);
		}
		return md5;
	}

	/** Path of a file a task gives to agents, when it is kept. */
	public Optional<Path> shared(String md5) {
		Path file = root.resolve(SHARED).resolve(checkDigest(md5));
		return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
	}

	public static boolean isDigest(String value) {
		return value != null && MD5.matcher(value).matches();
	}

	private Path agentDirectory(String agentUid) {
		if (agentUid == null || !AGENT.matcher(agentUid).matches() || agentUid.equals(SHARED)) {
			throw new IllegalArgumentException("Agent uid can not be used as a directory name");
		}
		return root.resolve(agentUid);
	}

	private static String checkDigest(String md5) {
		if (!isDigest(md5)) {
			throw new IllegalArgumentException("Not an MD5 digest");
		}
		return md5;
	}

	private static void createDirectory(Path directory) throws IOException {
		try {
			Files.createDirectories(directory.getParent());
			Files.createDirectory(directory, PosixFilePermissions.asFileAttribute(DIRECTORY));
		} catch (FileAlreadyExistsException e) {
			// kept from an earlier start
		}
		Files.setPosixFilePermissions(directory, DIRECTORY);
	}

	private static MessageDigest md5Digest() {
		try {
			return MessageDigest.getInstance("MD5");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	public static class TooLargeException extends IOException {
		private static final long serialVersionUID = 1L;

		TooLargeException(long maxSize) {
			super("File is larger than " + maxSize + " bytes");
		}
	}

	public static class ChecksumMismatchException extends IOException {
		private static final long serialVersionUID = 1L;

		ChecksumMismatchException(String md5) {
			super("Content does not have the digest " + md5);
		}
	}
}
