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

import java.util.Objects;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;

/**
 * Plugs the Parley Files viewer into a web application. In its {@code ServletContextListener} (or anywhere before the
 * application starts serving):
 *
 * <pre>
 * FilesViewerWeb.install(context, request -&gt; myLogin.accessOf(request));
 * </pre>
 *
 * That adds the viewer's API at {@code <context path>/files/api/} (the path is a {@link ViewerSettings} setting). The
 * page is in this jar, under {@code /parley-files/}: the host's page loads {@code parley-files/viewer.js} and calls
 * {@code ParleyFilesViewer.mount(element, options)}, or links to {@code parley-files/viewer.html} for a page of its own.
 * The host decides who may use it and what each user sees; it supplies the user's file systems with
 * {@link FilesAccess#getRoots()}.
 */
public final class FilesViewerWeb {

	/** the name of the servlet in the web application */
	public static final String SERVLET_NAME = "parley-files-viewer-web";

	private FilesViewerWeb() {
	}

	/** Plugs the viewer in with the settings read from the application's context parameters and system properties. */
	public static ServletRegistration.Dynamic install(ServletContext context, FilesHost host) {
		return install(context, host, ViewerSettings.fromContext(context));
	}

	/**
	 * Plugs the viewer in.
	 *
	 * @return the servlet's registration (for a multipart or async setting of the host's own)
	 * @throws IllegalStateException if something is already at the viewer's path or the viewer is already installed
	 */
	public static ServletRegistration.Dynamic install(ServletContext context, FilesHost host, ViewerSettings settings) {
		Objects.requireNonNull(context, "context");
		ServletRegistration.Dynamic reg = context.addServlet(SERVLET_NAME, new FilesServlet(host, settings));
		if( reg == null ) {
			throw new IllegalStateException("The Parley Files viewer is already installed in this web application");
		}
		reg.addMapping(settings.getPath()+"/api/*");
		reg.setLoadOnStartup(1);
		return reg;
	}
}
