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

import jakarta.servlet.http.HttpServletRequest;

/**
 * The web application the viewer is plugged into (parley-fsh-web, parley-mail-web ...). It owns the login: for each
 * request it says who is asking, or that nobody is.
 */
@FunctionalInterface
public interface FilesHost {

	/**
	 * @return what the user of the request's login session may reach, or null when nobody is logged in (the viewer
	 *         answers 401 and the page sends the user to the host's login)
	 */
	FilesAccess access(HttpServletRequest request);
}
