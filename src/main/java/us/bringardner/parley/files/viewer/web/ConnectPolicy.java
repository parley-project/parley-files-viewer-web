/**
 * <PRE>
 * 
 * Copyright Tony Bringarder 1998, 2026 <A href="http://bringardner.com/tony">Tony Bringardner</A>
 * 
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *       <A href="http://www.apache.org/licenses/LICENSE-2.0">http://www.apache.org/licenses/LICENSE-2.0</A>
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 *  </PRE>
 *   
 *	@author Tony Bringardner   
 */
package us.bringardner.parley.files.viewer.web;

import java.io.IOException;
import java.util.List;

/**
 * The host's rule for Connect. The web server opens the connection, so a user can aim it at any host the server can
 * reach; the host decides which protocols and hosts, how a secret is kept, and which servers are trusted (an sftp
 * server's key, for example). The viewer only asks.
 */
public interface ConnectPolicy {

	/** @return the protocols the user may use, in the order the page offers them (for example ftp, sftp, webdav) */
	List<String> getSchemes();

	/**
	 * Opens a connection.
	 *
	 * @param scheme   one of {@link #getSchemes()}
	 * @param host     the server (the host checks it against its own list)
	 * @param port     its port, or 0 for the protocol's own
	 * @param user     the user name, or null
	 * @param password the password, or null; the viewer does not keep it
	 * @param path     the folder to start in, or null for the file system's top
	 * @return the connection
	 * @throws IOException with the reason the user may be told (refused host, wrong password, untrusted key ...)
	 */
	FileConnection connect(String scheme, String host, int port, String user, char[] password, String path) throws IOException;

	/** @return true if {@link #connect(String, String, int, String, char[], byte[], String)} logs in with a private key for this protocol */
	default boolean offersKeys(String scheme) {
		return false;
	}

	/**
	 * Opens a connection, logging in with a private key (the viewer asks only where {@link #offersKeys(String)} is
	 * true). The key is what the user chose: the text of a key file, as bytes. The host does not keep it.
	 *
	 * @param privateKey the key file's text (an unencrypted PEM or OpenSSH private key); the viewer clears the array afterwards
	 * @throws IOException with the reason the user may be told (not a key, the server refuses it ...)
	 */
	default FileConnection connect(String scheme, String host, int port, String user, char[] password, byte[] privateKey, String path) throws IOException {
		if( privateKey != null ) {
			throw new IOException("Logging in with a key is not offered here");
		}
		return connect(scheme, host, port, user, password, path);
	}

	/**
	 * The key an ssh server offers, so the user can compare its fingerprint before trusting it. The host applies its
	 * own rule for which servers may be reached, as for {@link #connect}. Nothing is sent to the server but the
	 * start of the ssh handshake.
	 *
	 * @param scheme one of {@link #getSchemes()}
	 * @param port   the server's port, or 0 for the protocol's own
	 * @return the key and what the host's list says about it, or null when the protocol has no keys to trust
	 * @throws IOException with the reason the user may be told
	 */
	default HostKeyOffer fetchHostKey(String scheme, String host, int port) throws IOException {
		return null;
	}

	/**
	 * Adds a server's key to the host's trusted keys. The host fetches the key again and adds it only if its
	 * fingerprint is the one the user was shown and the server is not trusted with another key.
	 *
	 * @param fingerprint the fingerprint the user was shown
	 * @throws IOException with the reason: the key changed, the server is trusted with another key, ...
	 */
	default void trustHostKey(String scheme, String host, int port, String fingerprint) throws IOException {
		throw new IOException("Keys of servers can't be trusted here");
	}
}
