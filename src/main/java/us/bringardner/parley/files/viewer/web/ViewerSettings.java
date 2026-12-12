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

/**
 * How the viewer is set up in a web application. Each value has a default; {@link #fromContext(ServletContext)}
 * reads them from the application's context parameters, else system properties, named {@code parley.files.web.NAME}.
 */
public final class ViewerSettings {

	public static final String PROPERTY_PREFIX = "parley.files.web.";
	public static final String PROPERTY_PATH = "path";
	public static final String PROPERTY_MAX_UPLOAD_MB = "maxUploadMb";
	public static final String PROPERTY_MAX_EDIT_KB = "maxEditKb";
	public static final String PROPERTY_SEARCH_LIMIT = "searchLimit";
	public static final String PROPERTY_SEARCH_SECONDS = "searchSeconds";
	public static final String PROPERTY_MAX_CONNECTIONS = "maxConnections";
	public static final String PROPERTY_ORIGINS = "origins";

	public static final String DEFAULT_PATH = "/files";
	public static final long DEFAULT_MAX_UPLOAD_MB = 2048;
	public static final long DEFAULT_MAX_EDIT_KB = 1024;
	public static final int DEFAULT_SEARCH_LIMIT = 500;
	public static final int DEFAULT_SEARCH_SECONDS = 30;
	public static final int DEFAULT_MAX_CONNECTIONS = 5;

	private String path = DEFAULT_PATH;
	private long maxUploadMb = DEFAULT_MAX_UPLOAD_MB;
	private long maxEditKb = DEFAULT_MAX_EDIT_KB;
	private int searchLimit = DEFAULT_SEARCH_LIMIT;
	private int searchSeconds = DEFAULT_SEARCH_SECONDS;
	private int maxConnections = DEFAULT_MAX_CONNECTIONS;
	private String origins = "";

	/** @return the settings of the web application, read from its context parameters and system properties */
	public static ViewerSettings fromContext(ServletContext context) {
		Objects.requireNonNull(context, "context");
		ViewerSettings ret = new ViewerSettings();
		ret.setPath(get(context, PROPERTY_PATH, ret.path));
		ret.setMaxUploadMb(Long.parseLong(get(context, PROPERTY_MAX_UPLOAD_MB, String.valueOf(ret.maxUploadMb))));
		ret.setMaxEditKb(Long.parseLong(get(context, PROPERTY_MAX_EDIT_KB, String.valueOf(ret.maxEditKb))));
		ret.setSearchLimit(Integer.parseInt(get(context, PROPERTY_SEARCH_LIMIT, String.valueOf(ret.searchLimit))));
		ret.setSearchSeconds(Integer.parseInt(get(context, PROPERTY_SEARCH_SECONDS, String.valueOf(ret.searchSeconds))));
		ret.setMaxConnections(Integer.parseInt(get(context, PROPERTY_MAX_CONNECTIONS, String.valueOf(ret.maxConnections))));
		ret.setOrigins(get(context, PROPERTY_ORIGINS, ret.origins));
		return ret;
	}

	private static String get(ServletContext context, String name, String def) {
		String key = PROPERTY_PREFIX+name;
		String v = context.getInitParameter(key);
		if( v == null || v.trim().isEmpty() ) {
			v = System.getProperty(key);
		}
		return v == null || v.trim().isEmpty() ? def : v.trim();
	}

	/** @return where the viewer's API is, below the application's context path ("/files": the API is at /files/api/) */
	public String getPath() {
		return path;
	}

	public ViewerSettings setPath(String path) {
		String p = path.trim();
		while( p.endsWith("/") ) {
			p = p.substring(0, p.length()-1);
		}
		if( p.isEmpty() || p.charAt(0) != '/' ) {
			throw new IllegalArgumentException("The path must start with / and name a folder: "+path);
		}
		this.path = p;
		return this;
	}

	/** @return the most a user may upload in one file, in MB (0: no limit) */
	public long getMaxUploadMb() {
		return maxUploadMb;
	}

	public ViewerSettings setMaxUploadMb(long mb) {
		this.maxUploadMb = Math.max(0, mb);
		return this;
	}

	/** @return the biggest text file the page opens for editing, in KB */
	public long getMaxEditKb() {
		return maxEditKb;
	}

	public ViewerSettings setMaxEditKb(long kb) {
		this.maxEditKb = Math.max(1, kb);
		return this;
	}

	/** @return the most files a search lists */
	public int getSearchLimit() {
		return searchLimit;
	}

	public ViewerSettings setSearchLimit(int limit) {
		this.searchLimit = Math.max(1, limit);
		return this;
	}

	/** @return the most seconds a search runs */
	public int getSearchSeconds() {
		return searchSeconds;
	}

	public ViewerSettings setSearchSeconds(int seconds) {
		this.searchSeconds = Math.max(1, seconds);
		return this;
	}

	/** @return the most connections (Connect) a login session may have open at once */
	public int getMaxConnections() {
		return maxConnections;
	}

	public ViewerSettings setMaxConnections(int max) {
		this.maxConnections = Math.max(1, max);
		return this;
	}

	/** @return extra origins (besides the page's own) a change may come from, comma separated */
	public String getOrigins() {
		return origins;
	}

	public ViewerSettings setOrigins(String origins) {
		this.origins = origins == null ? "" : origins;
		return this;
	}
}
