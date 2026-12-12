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

/**
 * The key an ssh server offers, for the user to compare with the server's own fingerprint before the host trusts
 * it (the viewer shows it and asks; the host keeps the trusted keys).
 */
public class HostKeyOffer {

	/** what the host's list of trusted keys says about the key */
	public enum State {
		/** the server is not in the list: the user may be asked to trust it */
		UNKNOWN,
		/** the list holds this key already */
		TRUSTED,
		/** the list holds another key for the server: it is never replaced here (the server may be an impostor) */
		CHANGED
	}

	private final String host;
	private final int port;
	private final String type;
	private final String fingerprint;
	private final State state;

	/**
	 * @param host        the server
	 * @param port        its port
	 * @param type        the kind of key (ssh-ed25519 ...)
	 * @param fingerprint the key's fingerprint, as ssh shows it (SHA256:...)
	 * @param state       what the host's list says
	 */
	public HostKeyOffer(String host, int port, String type, String fingerprint, State state) {
		this.host = host;
		this.port = port;
		this.type = type;
		this.fingerprint = fingerprint;
		this.state = state;
	}

	public String getHost() {
		return host;
	}

	public int getPort() {
		return port;
	}

	public String getType() {
		return type;
	}

	public String getFingerprint() {
		return fingerprint;
	}

	public State getState() {
		return state;
	}
}
