/*
*
*    Copyright © 2015-2016 Tübitak ULAKBIM
*
*    This file is part of Lider Ahenk.
*
*    Lider Ahenk is free software: you can redistribute it and/or modify
*    it under the terms of the GNU General Public License as published by
*    the Free Software Foundation, either version 3 of the License, or
*    (at your option) any later version.
*
*    Lider Ahenk is distributed in the hope that it will be useful,
*    but WITHOUT ANY WARRANTY; without even the implied warranty of
*    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
*    GNU General Public License for more details.
*
*    You should have received a copy of the GNU General Public License
*    along with Lider Ahenk.  If not, see <http://www.gnu.org/licenses/>.
*/
package tr.org.lider.utils;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.FileSystemUtils;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

/**
 * Copies agent files from and to the file server over SFTP. The password
 * stays in this process: no command with the password in its arguments is
 * started.
 * 
 * @author <a href="mailto:emre.akkaya@agem.com.tr">Emre Akkaya</a>
 * @author <a href="mailto:caner.feyzullahoglu@agem.com.tr">Caner
 *         Feyzullahoglu</a>
 *
 */
public class FileCopyUtils {

	private static Logger logger = LoggerFactory.getLogger(FileCopyUtils.class);

	private static final int DEFAULT_PORT = 22;

	/** Limit for connecting and for each read from the file server. */
	static final int TIMEOUT_MILLIS = 30_000;

	public byte[] copyFile(String host, Integer port, String username, String password, String filePath,
			String destPath) throws IOException, InterruptedException {
		if (host == null || username == null || filePath == null || destPath == null) {
			throw new IllegalArgumentException(
					"Host, username, file path and destination path parameters cannot be null.");
		}

		// Create directory if not exists
		Path directory = Paths.get(destPath);
		try {
			Files.createDirectories(directory);
		} catch (IOException e) {
			logger.error("Target directory {} could not be created: {}", destPath, e.getMessage());
			return null;
		}
		logger.info("Created target directory");

		// Copy file
		Path file = directory.resolve(Paths.get(filePath).getFileName().toString());
		Session session = null;
		ChannelSftp sftp = null;
		try {
			session = openSession(host, port, username, password);
			sftp = openSftp(session);
			try (OutputStream out = Files.newOutputStream(file)) {
				sftp.get(filePath, out);
			}
		} catch (JSchException | SftpException e) {
			logger.error("File {} could not be copied from {}: {}", filePath, host, e.getMessage());
			return null;
		} finally {
			disconnect(sftp, session);
		}

		byte[] data = Files.readAllBytes(file);
		logger.debug("File bytes received: {}", data.length);

		return data;
	}

	/**
	 * Copies the remote file into a new directory that only this process can
	 * read, returns its bytes and removes the directory, also when the copy
	 * fails. Two results arriving at the same time can not see or overwrite
	 * each other's file.
	 */
	public byte[] fetchFile(String host, Integer port, String username, String password, String filePath)
			throws IOException, InterruptedException {
		Path directory = Files.createTempDirectory("lider-");
		try {
			return copyFile(host, port, username, password, filePath, directory.toString());
		} finally {
			try {
				FileSystemUtils.deleteRecursively(directory);
			} catch (IOException e) {
				logger.error("Temporary directory {} could not be removed: {}", directory, e.getMessage());
			}
		}
	}

	/**
	 * Sends the given byte array to the remote machine as a file named by its
	 * MD5 digest, creating the destination directory when it is missing.
	 * Returns the absolute path of sent file at remote machine.
	 * 
	 * @param host
	 * @param port
	 * @param username
	 * @param password
	 * @param fileAsByteArr
	 * @param destPath
	 * @return the absolute path of sent file at remote machine.
	 * @throws IOException when the file could not be sent
	 * @throws InterruptedException
	 * 
	 * @author Caner Feyzullahoglu
	 */
	public String sendFile(String host, Integer port, String username, String password, byte[] fileAsByteArr,
			String destPath) throws IOException, InterruptedException {
		if (host == null || username == null || fileAsByteArr == null || destPath == null) {
			throw new IllegalArgumentException(
					"Host, username, file byte array and destination path parameters cannot be null.");
		}

		String fileName = getMD5ofFile(fileAsByteArr);
		String remotePath = destPath.endsWith(File.separator) ? destPath + fileName
				: destPath + File.separator + fileName;

		logger.info("destPath: " + destPath);
		Session session = null;
		ChannelSftp sftp = null;
		try {
			session = openSession(host, port, username, password);
			sftp = openSftp(session);
			createDirectories(sftp, destPath);
			sftp.put(new ByteArrayInputStream(fileAsByteArr), remotePath);
		} catch (JSchException | SftpException e) {
			throw new IOException("File could not be sent to " + host + ": " + e.getMessage(), e);
		} finally {
			disconnect(sftp, session);
		}

		return remotePath;
	}

	private static Session openSession(String host, Integer port, String username, String password)
			throws JSchException {
		Session session = new JSch().getSession(username, host, port != null ? port : DEFAULT_PORT);
		// only through PasswordUserInfo, which gives it once for each method
		session.setUserInfo(new PasswordUserInfo(password));
		Properties config = new Properties();
		// as before with ssh -oStrictHostKeyChecking=no -oUserKnownHostsFile=/dev/null
		config.put("StrictHostKeyChecking", "no");
		config.put("PreferredAuthentications", "password,keyboard-interactive");
		// strongest first among what jsch 0.1.55 has; the others for older servers
		config.put("cipher.c2s", "aes256-ctr,aes192-ctr,aes128-ctr");
		config.put("cipher.s2c", "aes256-ctr,aes192-ctr,aes128-ctr");
		config.put("mac.c2s", "hmac-sha2-256,hmac-sha1");
		config.put("mac.s2c", "hmac-sha2-256,hmac-sha1");
		session.setConfig(config);
		session.setTimeout(TIMEOUT_MILLIS);
		session.connect(TIMEOUT_MILLIS);
		return session;
	}

	private static ChannelSftp openSftp(Session session) throws JSchException {
		ChannelSftp sftp = (ChannelSftp) session.openChannel("sftp");
		sftp.connect(TIMEOUT_MILLIS);
		return sftp;
	}

	private static void disconnect(ChannelSftp sftp, Session session) {
		if (sftp != null) {
			sftp.disconnect();
		}
		if (session != null) {
			session.disconnect();
		}
	}

	/**
	 * Creates the remote directory and its missing parents.
	 */
	private static void createDirectories(ChannelSftp sftp, String directory) throws SftpException {
		StringBuilder path = new StringBuilder(directory.startsWith("/") ? "/" : "");
		for (String part : directory.split("/")) {
			if (part.isEmpty()) {
				continue;
			}
			path.append(part);
			String current = path.toString();
			if (!isDirectory(sftp, current)) {
				try {
					sftp.mkdir(current);
				} catch (SftpException e) {
					// made at the same time by another transfer
					if (!isDirectory(sftp, current)) {
						throw e;
					}
				}
			}
			path.append('/');
		}
	}

	private static boolean isDirectory(ChannelSftp sftp, String path) throws SftpException {
		try {
			SftpATTRS attrs = sftp.stat(path);
			return attrs.isDir();
		} catch (SftpException e) {
			if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
				return false;
			}
			throw e;
		}
	}

	/**
	 * Gives the password once for each method: once for password
	 * authentication and once for the hidden prompt of keyboard-interactive
	 * authentication. A wrong password is not tried again, so it does not use
	 * up the attempts the server allows.
	 */
	static class PasswordUserInfo implements UserInfo, UIKeyboardInteractive {

		private final String password;

		private boolean passwordGiven;

		private boolean answered;

		PasswordUserInfo(String password) {
			this.password = password;
		}

		@Override
		public String[] promptKeyboardInteractive(String destination, String name, String instruction,
				String[] prompt, boolean[] echo) {
			if (password == null || answered || prompt.length != 1 || echo[0]) {
				return null;
			}
			answered = true;
			return new String[] { password };
		}

		@Override
		public String getPassphrase() {
			return null;
		}

		@Override
		public String getPassword() {
			return password;
		}

		@Override
		public boolean promptPassword(String message) {
			if (password == null || passwordGiven) {
				return false;
			}
			passwordGiven = true;
			return true;
		}

		@Override
		public boolean promptPassphrase(String message) {
			return false;
		}

		@Override
		public boolean promptYesNo(String message) {
			return false;
		}

		@Override
		public void showMessage(String message) {
		}
	}

	private static String getMD5ofFile(byte[] inputBytes) {

		MessageDigest digest;
		String result = null;
		try {
			digest = MessageDigest.getInstance("MD5");
			byte[] hashBytes = digest.digest(inputBytes);

			final StringBuilder builder = new StringBuilder();
			for (byte b : hashBytes) {
				builder.append(String.format("%02x", b));
			}
			result = builder.toString();
		} catch (NoSuchAlgorithmException e) {
			e.printStackTrace();
		}

		return result;
	}

}
