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

/**
 * Thrown by {@link ConnectPolicy#connect} when the server's key is not one the host trusts. The page then asks the
 * host for the key ({@link ConnectPolicy#fetchHostKey}), shows its fingerprint and, if the user trusts it, tries again.
 */
public class UntrustedHostKeyException extends IOException {

	private static final long serialVersionUID = 1L;

	public UntrustedHostKeyException(String message) {
		super(message);
	}
}
