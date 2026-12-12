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
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.json.JsonArrayBuilder;
import us.bringardner.parley.json.JsonObjectBuilder;
import us.bringardner.parley.json.JsonValue;
import us.bringardner.parley.json.ParleyJson;

/**
 * The viewer's API: JSON over HTTP, at {@code <path>/api/<action>} (path from {@link ViewerSettings}). The host's login
 * decides who is asking ({@link FilesHost}); every path is resolved below the top of one of the user's file systems.
 * <ul>
 * <li>Reading (GET, the session cookie is enough): {@code session}, {@code list}, {@code properties}, {@code text},
 * {@code download}, {@code view}, {@code zip}, {@code favorites}.</li>
 * <li>Changing (POST or PUT, with the headers {@code X-Files-Web: 1} and {@code X-Files-Csrf}, and the page's own origin):
 * {@code upload}, {@code mkdir}, {@code newfile}, {@code rename}, {@code delete}, {@code copy}, {@code move}, {@code save},
 * {@code search}, {@code compress}, {@code expand}, {@code connect}, {@code disconnect}, {@code favorites/add},
 * {@code favorites/remove}.</li>
 * </ul>
 */
public class FilesServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;

	static final String HEADER_WEB = "X-Files-Web";
	static final String HEADER_CSRF = "X-Files-Csrf";

	private final transient FilesHost host;
	private final transient ViewerSettings settings;

	public FilesServlet(FilesHost host, ViewerSettings settings) {
		this.host = Objects.requireNonNull(host, "host");
		this.settings = Objects.requireNonNull(settings, "settings");
	}

	@Override
	protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
		resp.setHeader("X-Content-Type-Options", "nosniff");
		resp.setHeader("Cache-Control", "no-store");
		resp.setHeader("Referrer-Policy", "no-referrer");
		try {
			FilesAccess access = host.access(req);
			if( access == null ) {
				throw new ApiException(401, "Log in first");
			}
			String method = req.getMethod();
			boolean reads = method.equals("GET") || method.equals("HEAD");
			if( !reads ) {
				checkChange(req, access);
			}
			String action = req.getPathInfo() == null ? "" : req.getPathInfo().replaceAll("^/+|/+$", "");
			Context c = new Context(req, resp, access);
			if( reads ) {
				read(action, c);
			} else if( method.equals("POST") || method.equals("PUT") ) {
				change(action, c);
			} else {
				throw new ApiException(405, "Not a request the viewer answers");
			}
		} catch (ApiException e) {
			fail(resp, e);
		} catch (IOException e) {
			fail(resp, new ApiException(400, message(e)));
		} catch (RuntimeException e) {
			if( !resp.isCommitted() ) {
				fail(resp, new ApiException(400, message(e)));
			}
		}
	}

	private static String message(Exception e) {
		String m = e.getMessage();
		return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
	}

	// ---------------------------------------------------------------- what a request has

	/** a request, its answer, and who is asking */
	private class Context {
		final HttpServletRequest req;
		final HttpServletResponse resp;
		final FilesAccess access;
		private Map<String,Volume> volumes;
		private JsonValue body;

		Context(HttpServletRequest req, HttpServletResponse resp, FilesAccess access) {
			this.req = req;
			this.resp = resp;
			this.access = access;
		}

		ViewerState state() {
			HttpSession session = req.getSession(true);
			synchronized (session) {
				ViewerState s = (ViewerState) session.getAttribute(ViewerState.ATTRIBUTE);
				if( s == null ) {
					s = new ViewerState();
					session.setAttribute(ViewerState.ATTRIBUTE, s);
				}
				return s;
			}
		}

		Map<String,Volume> volumes() {
			if( volumes == null ) {
				Map<String,Volume> ret = new LinkedHashMap<>();
				List<FileRoot> roots = access.getRoots();
				for(int i = 0; i < roots.size(); i++) {
					FileRoot r = roots.get(i);
					ret.put("r"+i, new Volume("r"+i, r.getName(), r.getRoot(), r.isReadOnly(), null));
				}
				for(Volume v : state().connections()) {
					ret.put(v.id, v);
				}
				volumes = ret;
			}
			return volumes;
		}

		Volume volume(String id) throws ApiException {
			Volume v = id == null ? null : volumes().get(id);
			if( v == null ) {
				throw new ApiException(404, "That file system is not there (it may have been disconnected)");
			}
			return v;
		}

		Volume writable(String id) throws ApiException {
			Volume v = volume(id);
			if( v.readOnly ) {
				throw new ApiException(403, v.name+" is read only");
			}
			return v;
		}

		String param(String name) {
			return req.getParameter(name);
		}

		JsonValue body() throws IOException, ApiException {
			if( body == null ) {
				try (InputStream in = req.getInputStream()) {
					byte[] b = in.readNBytes(1024*1024+1);
					if( b.length > 1024*1024 ) {
						throw new ApiException(413, "The request is too big");
					}
					try {
						body = ParleyJson.parse(new java.io.ByteArrayInputStream(b));
					} catch (RuntimeException e) {
						throw new ApiException(400, "The request is not JSON");
					}
				}
			}
			return body;
		}
	}

	private static String str(JsonValue o, String key, String def) {
		return o.getOrAbsent(key).map(v -> v.valueOrNull().isPresent() ? v.string() : def).orElse(def);
	}

	private static long num(JsonValue o, String key, long def) {
		return o.getOrAbsent(key).map(v -> v.valueOrNull().isPresent() ? v.toLong() : def).orElse(def);
	}

	private static boolean flag(JsonValue o, String key) {
		return o.getOrAbsent(key).map(v -> v.valueOrNull().isPresent() && v.bool()).orElse(false);
	}

	private static List<String> names(JsonValue o, String key) throws ApiException {
		List<String> ret = new ArrayList<>();
		JsonValue list = o.getOrAbsent(key).orElse(null);
		if( list == null ) {
			throw new ApiException(400, "Say which files");
		}
		for(JsonValue v : list.elements()) {
			ret.add(v.string());
		}
		if( ret.isEmpty() ) {
			throw new ApiException(400, "Say which files");
		}
		return ret;
	}

	/** @return the folder or file at path in the volume; it must exist */
	private static FileSource existing(Volume v, String path) throws IOException, ApiException {
		FileSource f = Paths.resolve(v.root, path);
		if( !f.exists() ) {
			throw new ApiException(404, (path == null || path.isEmpty() ? "/" : path)+" is not there");
		}
		return f;
	}

	// ---------------------------------------------------------------- the checks for a change

	/** a change must come from the page: its own origin, the headers a form on another site can't send, and the session's token */
	private void checkChange(HttpServletRequest req, FilesAccess access) throws ApiException {
		if( !"1".equals(req.getHeader(HEADER_WEB)) ) {
			throw new ApiException(403, "Not from the viewer's page");
		}
		String origin = req.getHeader("Origin");
		if( origin != null && !origin.equals("null") && !sameOrigin(origin, req) ) {
			throw new ApiException(403, "Not from this site's page");
		}
		String token = access.getCsrfToken();
		String sent = req.getHeader(HEADER_CSRF);
		if( token == null || token.isEmpty() || sent == null
				|| !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), sent.getBytes(StandardCharsets.UTF_8)) ) {
			throw new ApiException(403, "The page's token is wrong: load the page again");
		}
	}

	/**
	 * Does the Origin name this site? The name and port come from the container's view of the request (the Host header
	 * is not always there, HTTP/2 has none), with the Host header as a second chance behind a proxy, and then the
	 * origins the host's settings name.
	 */
	private boolean sameOrigin(String origin, HttpServletRequest req) {
		String base = req.getScheme() + "://" + req.getServerName();
		int port = req.getServerPort();
		boolean standard = (req.isSecure() && port == 443) || (!req.isSecure() && port == 80);
		if( origin.equalsIgnoreCase(standard || port <= 0 ? base : base + ":" + port) ) {
			return true;
		}
		String host = req.getHeader("Host");
		if( host != null && (origin.equalsIgnoreCase("http://" + host) || origin.equalsIgnoreCase("https://" + host)) ) {
			return true;
		}
		for(String o : settings.getOrigins().split(",")) {
			if( !o.trim().isEmpty() && o.trim().equalsIgnoreCase(origin) ) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- answering

	private static void send(HttpServletResponse resp, int status, JsonValue body) throws IOException {
		resp.setStatus(status);
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		resp.getWriter().write(body.toString());
	}

	private static void fail(HttpServletResponse resp, ApiException e) throws IOException {
		if( resp.isCommitted() ) {
			return;
		}
		resp.reset();
		resp.setHeader("X-Content-Type-Options", "nosniff");
		resp.setHeader("Cache-Control", "no-store");
		send(resp, e.status, e.body != null ? e.body : ParleyJson.object().put("error", e.getMessage()).build());
	}

	// ---------------------------------------------------------------- reading

	private void read(String action, Context c) throws IOException, ApiException {
		switch( action ) {
		case "session":
			send(c.resp, 200, session(c));
			break;
		case "list":
			send(c.resp, 200, list(c));
			break;
		case "properties":
			send(c.resp, 200, properties(c));
			break;
		case "text":
			text(c);
			break;
		case "download":
			download(c, false);
			break;
		case "view":
			download(c, true);
			break;
		case "zip":
			zip(c);
			break;
		case "favorites":
			favorites(c);
			break;
		default:
			throw new ApiException(404, "There is no \""+action+"\"");
		}
	}

	private JsonValue session(Context c) throws IOException {
		ConnectPolicy connect = c.access.getConnectPolicy();
		JsonObjectBuilder o = ParleyJson.object().put("user", c.access.getUser()).put("csrf", c.access.getCsrfToken())
				.put("canConnect", connect != null).put("hasFavorites", c.access.getFavoritesStore() != null)
				.put("maxUploadMb", settings.getMaxUploadMb()).put("maxEditKb", settings.getMaxEditKb());
		JsonArrayBuilder schemes = ParleyJson.array();
		if( connect != null ) {
			for(String s : connect.getSchemes()) {
				schemes.add(s);
			}
		}
		o.put("schemes", schemes.build());
		JsonArrayBuilder keys = ParleyJson.array();
		if( connect != null ) {
			for(String s : connect.getSchemes()) {
				if( connect.offersKeys(s) ) {
					keys.add(s);
				}
			}
		}
		o.put("keySchemes", keys.build());
		JsonArrayBuilder vols = ParleyJson.array();
		for(Volume v : c.volumes().values()) {
			vols.add(ParleyJson.object().put("id", v.id).put("name", v.name).put("readOnly", v.readOnly).put("remote", v.isRemote()).build());
		}
		return o.put("volumes", vols.build()).build();
	}

	private JsonValue list(Context c) throws IOException, ApiException {
		Volume v = c.volume(c.param("v"));
		String path = Paths.clean(c.param("path"));
		FileSource folder = existing(v, path);
		if( !FileOperations.isFolder(folder) ) {
			throw new ApiException(400, path+" is not a folder");
		}
		JsonArrayBuilder entries = ParleyJson.array();
		for(FileSource f : FileOperations.list(folder)) {
			entries.add(entry(f));
		}
		return ParleyJson.object().put("v", v.id).put("path", path).put("readOnly", v.readOnly).put("entries", entries.build()).build();
	}

	private static JsonValue entry(FileSource f) {
		boolean folder = FileOperations.isFolder(f);
		boolean link = FileOperations.isLink(f);
		long size = 0;
		long modified = 0;
		boolean hidden = false;
		try {
			size = folder ? 0 : f.length();
			modified = f.lastModified();
			hidden = f.isHidden();
		} catch (IOException e) {
			// (an entry that can't be read is still listed)
		}
		String kind = folder ? "folder" : FileOperations.isArchive(f) ? "archive" : "file";
		return ParleyJson.object().put("name", f.getName()).put("kind", kind).put("link", link).put("size", size)
				.put("modified", modified).put("hidden", hidden).build();
	}

	private JsonValue properties(Context c) throws IOException, ApiException {
		Volume v = c.volume(c.param("v"));
		String path = Paths.clean(c.param("path"));
		FileSource f = existing(v, path);
		JsonObjectBuilder o = ParleyJson.object().put("name", path.equals("/") ? v.name : f.getName()).put("path", path)
				.put("kind", FileOperations.isFolder(f) ? "folder" : "file").put("size", FileOperations.isFolder(f) ? 0 : f.length())
				.put("modified", f.lastModified());
		try {
			o.put("readable", f.canRead()).put("writable", f.canWrite() && !v.readOnly).put("executable", f.canExecute());
		} catch (IOException | RuntimeException e) {
			// (some file systems have no such rights)
		}
		try {
			if( f.getOwner() != null ) {
				o.put("owner", f.getOwner().getName());
			}
			if( f.getGroup() != null ) {
				o.put("group", f.getGroup().getName());
			}
		} catch (IOException | RuntimeException e) {
			// (some file systems have no owner)
		}
		try {
			FileSource target = f.getLinkedTo();
			if( target != null ) {
				o.put("linkText", f.getLinkText());
			}
		} catch (IOException | RuntimeException e) {
			// (not a link)
		}
		if( FileOperations.isFolder(f) ) {
			FileSource[] kids = f.listFiles();
			o.put("items", kids == null ? 0 : kids.length);
		}
		return o.build();
	}

	private void text(Context c) throws IOException, ApiException {
		Volume v = c.volume(c.param("v"));
		FileSource f = existing(v, Paths.clean(c.param("path")));
		FileOperations.Text t;
		try {
			t = FileOperations.readText(f, settings.getMaxEditKb()*1024);
		} catch (FileOperations.NotText e) {
			throw new ApiException(415, message(e));
		}
		send(c.resp, 200, ParleyJson.object().put("text", t.text).put("modified", t.modified).put("length", t.length)
				.put("readOnly", v.readOnly).build());
	}

	/** file types the page shows in place (never svg or html: they run scripts) */
	private static String inlineType(String name) {
		String n = name.toLowerCase(Locale.ROOT);
		String ext = n.substring(n.lastIndexOf('.')+1);
		switch( ext ) {
		case "png": return "image/png";
		case "jpg": case "jpeg": return "image/jpeg";
		case "gif": return "image/gif";
		case "webp": return "image/webp";
		case "bmp": return "image/bmp";
		case "pdf": return "application/pdf";
		case "txt": case "log": case "md": case "json": case "xml": case "csv": case "properties": case "java": case "js":
		case "css": case "html": case "htm": case "yaml": case "yml": case "sh": case "ini": case "conf": case "svg":
			return "text/plain; charset=UTF-8";
		default:
			return null;
		}
	}

	private void download(Context c, boolean inline) throws IOException, ApiException {
		Volume v = c.volume(c.param("v"));
		FileSource f = existing(v, Paths.clean(c.param("path")));
		if( !f.isFile() ) {
			throw new ApiException(400, f.getName()+" is not a file");
		}
		String type = inline ? inlineType(f.getName()) : null;
		if( inline && type == null ) {
			throw new ApiException(415, "The page can't show "+f.getName()+": download it");
		}
		HttpServletResponse resp = c.resp;
		resp.setContentType(type == null ? "application/octet-stream" : type);
		// (whatever is in the file, it can't run in the page: no scripts, no framing, no sniffing)
		// (a sandboxed page can't be shown by the browser's own PDF viewer, which holds no script from the file either way)
		boolean pdf = "application/pdf".equals(type);
		resp.setHeader("Content-Security-Policy", pdf ? "default-src 'none'; style-src 'unsafe-inline'; img-src 'self' data:"
				: "sandbox; default-src 'none'; img-src 'self'; style-src 'unsafe-inline'");
		resp.setHeader("Content-Disposition", (inline ? "inline" : "attachment")+"; "+disposition(f.getName()));
		long length = f.length();
		if( length >= 0 ) {
			resp.setContentLengthLong(length);
		}
		try (InputStream in = f.getInputStream(); OutputStream out = resp.getOutputStream()) {
			in.transferTo(out);
		}
	}

	/** filename= for old browsers and filename*= (RFC 5987) for the real name */
	static String disposition(String name) {
		StringBuilder ascii = new StringBuilder();
		for(char ch : name.toCharArray()) {
			ascii.append(ch < 0x20 || ch > 0x7e || ch == '"' || ch == '\\' || ch == '%' ? '_' : ch);
		}
		StringBuilder utf = new StringBuilder();
		for(byte b : name.getBytes(StandardCharsets.UTF_8)) {
			int x = b & 0xff;
			if( (x >= 'a' && x <= 'z') || (x >= 'A' && x <= 'Z') || (x >= '0' && x <= '9') || x == '.' || x == '-' || x == '_' ) {
				utf.append((char) x);
			} else {
				utf.append('%').append(String.format("%02X", x));
			}
		}
		return "filename=\""+ascii+"\"; filename*=UTF-8''"+utf;
	}

	private void zip(Context c) throws IOException, ApiException {
		Volume v = c.volume(c.param("v"));
		String path = Paths.clean(c.param("path"));
		FileSource folder = existing(v, path);
		String[] given = c.req.getParameterValues("n");
		List<String> names = given == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(given));
		String zipName;
		if( names.isEmpty() ) {
			// (the whole folder)
			String own = path.equals("/") ? v.name : folder.getName();
			names.add(null);
			zipName = own+".zip";
		} else {
			zipName = (names.size() == 1 ? names.get(0) : (path.equals("/") ? v.name : folder.getName()))+".zip";
		}
		HttpServletResponse resp = c.resp;
		resp.setContentType("application/zip");
		resp.setHeader("Content-Disposition", "attachment; "+disposition(zipName));
		try (OutputStream out = resp.getOutputStream()) {
			if( names.get(0) == null ) {
				FileOperations.zipFolderContents(folder, out);
			} else {
				for(String n : names) {
					Paths.checkName(n);
					if( !folder.getChild(n).exists() ) {
						throw new ApiException(404, n+" is not there");
					}
				}
				FileOperations.zip(folder, names, out);
			}
		}
	}

	private void favorites(Context c) throws IOException, ApiException {
		FavoritesStore store = c.access.getFavoritesStore();
		if( store == null ) {
			throw new ApiException(404, "There are no favorites here");
		}
		JsonArrayBuilder list = ParleyJson.array();
		for(JsonValue f : new Favorites(store).list()) {
			list.add(f);
		}
		send(c.resp, 200, ParleyJson.object().put("favorites", list.build()).build());
	}

	// ---------------------------------------------------------------- changing

	private void change(String action, Context c) throws IOException, ApiException {
		switch( action ) {
		case "upload":
			upload(c);
			return;
		case "connect":
			connect(c);
			return;
		case "hostkey":
			hostKey(c, false);
			return;
		case "trust":
			hostKey(c, true);
			return;
		default:
			break;
		}
		JsonValue b = c.body();
		switch( action ) {
		case "mkdir": {
			Volume v = c.writable(str(b, "v", null));
			FileOperations.mkdir(existing(v, Paths.clean(str(b, "path", "/"))), str(b, "name", ""));
			send(c.resp, 200, ok());
			break;
		}
		case "newfile": {
			Volume v = c.writable(str(b, "v", null));
			FileOperations.newFile(existing(v, Paths.clean(str(b, "path", "/"))), str(b, "name", ""));
			send(c.resp, 200, ok());
			break;
		}
		case "rename": {
			Volume v = c.writable(str(b, "v", null));
			FileOperations.rename(existing(v, Paths.clean(str(b, "path", "/"))), str(b, "from", ""), str(b, "to", ""));
			send(c.resp, 200, ok());
			break;
		}
		case "delete": {
			Volume v = c.writable(str(b, "v", null));
			FileSource folder = existing(v, Paths.clean(str(b, "path", "/")));
			int count = 0;
			for(String n : names(b, "names")) {
				FileSource f = folder.getChild(Paths.checkName(n));
				if( f.exists() ) {
					count += FileOperations.delete(f);
				}
			}
			send(c.resp, 200, ParleyJson.object().put("deleted", count).build());
			break;
		}
		case "copy":
		case "move":
			transfer(c, b, action.equals("move"));
			break;
		case "save":
			save(c, b);
			break;
		case "search":
			search(c, b);
			break;
		case "compress": {
			Volume v = c.writable(str(b, "v", null));
			String zip = FileOperations.compress(existing(v, Paths.clean(str(b, "path", "/"))), names(b, "names"));
			send(c.resp, 200, ParleyJson.object().put("name", zip).build());
			break;
		}
		case "expand": {
			Volume v = c.writable(str(b, "v", null));
			long max = settings.getMaxUploadMb() <= 0 ? 0 : settings.getMaxUploadMb()*1024*1024;
			String made = FileOperations.expand(existing(v, Paths.join(Paths.clean(str(b, "path", "/")), Paths.checkName(str(b, "name", "")))), max);
			send(c.resp, 200, ParleyJson.object().put("name", made).build());
			break;
		}
		case "disconnect": {
			String id = str(b, "v", "");
			if( !c.state().remove(id) ) {
				throw new ApiException(404, "That connection is not there");
			}
			send(c.resp, 200, ok());
			break;
		}
		case "favorites/add":
			addFavorite(c, b);
			break;
		case "favorites/remove": {
			FavoritesStore store = c.access.getFavoritesStore();
			if( store == null ) {
				throw new ApiException(404, "There are no favorites here");
			}
			new Favorites(store).remove(str(b, "name", ""));
			send(c.resp, 200, ok());
			break;
		}
		default:
			throw new ApiException(404, "There is no \""+action+"\"");
		}
	}

	private static JsonValue ok() {
		return ParleyJson.object().put("ok", true).build();
	}

	private void upload(Context c) throws IOException, ApiException {
		Volume v = c.writable(c.param("v"));
		FileSource folder = existing(v, Paths.clean(c.param("path")));
		String name = Paths.checkName(c.param("name"));
		boolean overwrite = "1".equals(c.param("overwrite"));
		long max = settings.getMaxUploadMb() <= 0 ? Long.MAX_VALUE : settings.getMaxUploadMb()*1024*1024;
		if( c.req.getContentLengthLong() > max ) {
			throw new ApiException(413, name+" is bigger than the "+settings.getMaxUploadMb()+" MB a file may be");
		}
		FileSource dest = folder.getChild(name);
		if( dest.exists() && !overwrite ) {
			throw new ApiException(409, name+" is already there", ParleyJson.object().put("error", name+" is already there")
					.put("conflicts", ParleyJson.array().add(name).build()).build());
		}
		// (written under another name and renamed, so a failed upload leaves nothing half written under the name)
		FileSource temp = folder.getChild(".uploading-"+UUID.randomUUID());
		long total = 0;
		boolean done = false;
		try (InputStream in = c.req.getInputStream(); OutputStream out = temp.getOutputStream(false)) {
			byte[] buffer = new byte[64*1024];
			int n;
			while( (n = in.read(buffer)) >= 0 ) {
				total += n;
				if( total > max ) {
					throw new ApiException(413, name+" is bigger than the "+settings.getMaxUploadMb()+" MB a file may be");
				}
				out.write(buffer, 0, n);
			}
			done = true;
		} finally {
			if( !done ) {
				try {
					temp.delete();
				} catch (IOException | RuntimeException e) {
					// (the upload's own failure is what to tell)
				}
			}
		}
		try {
			if( dest.exists() ) {
				dest.delete();
			}
			if( !temp.renameTo(dest) ) {
				throw new IOException("Could not save "+name);
			}
		} catch (IOException | RuntimeException e) {
			try {
				temp.delete();
			} catch (IOException | RuntimeException ignored) {
				// (see above)
			}
			throw e;
		}
		send(c.resp, 200, ParleyJson.object().put("name", name).put("size", total).build());
	}

	private void transfer(Context c, JsonValue b, boolean move) throws IOException, ApiException {
		Volume from = move ? c.writable(str(b, "v", null)) : c.volume(str(b, "v", null));
		Volume to = c.writable(str(b, "toV", null));
		String fromPath = Paths.clean(str(b, "path", "/"));
		String toPath = Paths.clean(str(b, "toPath", "/"));
		List<String> names = names(b, "names");
		if( from == to ) {
			// a folder can't go into itself
			for(String n : names) {
				String own = Paths.join(fromPath, Paths.checkName(n));
				if( Paths.isSameOrBelow(own, toPath) && FileOperations.isFolder(Paths.resolve(from.root, own)) ) {
					throw new ApiException(400, "A folder can't be put into itself");
				}
			}
		}
		FileSource src = existing(from, fromPath);
		FileSource dest = existing(to, toPath);
		FileOperations.Conflict mode;
		try {
			mode = FileOperations.Conflict.of(str(b, "conflict", ""));
		} catch (IllegalArgumentException e) {
			throw new ApiException(400, "Not a way to settle a clash: "+str(b, "conflict", ""));
		}
		if( move && from == to && fromPath.equals(toPath) ) {
			throw new ApiException(400, "They are already in that folder");
		}
		FileOperations.Result r = move ? FileOperations.move(src, names, dest, mode) : FileOperations.copy(src, names, dest, mode);
		if( !r.conflicts.isEmpty() ) {
			JsonArrayBuilder list = ParleyJson.array();
			for(String n : r.conflicts) {
				list.add(n);
			}
			throw new ApiException(409, "Some are already there", ParleyJson.object().put("error", "Some are already there")
					.put("conflicts", list.build()).build());
		}
		send(c.resp, 200, ParleyJson.object().put("done", r.done).put("skipped", r.skipped).build());
	}

	private void save(Context c, JsonValue b) throws IOException, ApiException {
		Volume v = c.writable(str(b, "v", null));
		FileSource f = Paths.resolve(v.root, Paths.clean(str(b, "path", "/")));
		String text = str(b, "text", "");
		if( text.getBytes(StandardCharsets.UTF_8).length > settings.getMaxEditKb()*1024 ) {
			throw new ApiException(413, "The text is longer than the "+settings.getMaxEditKb()+" KB the page saves");
		}
		long expected = flag(b, "force") ? -1 : num(b, "modified", -1);
		if( !FileOperations.saveText(f, text, expected) ) {
			throw new ApiException(409, f.getName()+" was changed by someone else since you opened it",
					ParleyJson.object().put("error", f.getName()+" was changed by someone else since you opened it").put("changed", true).build());
		}
		send(c.resp, 200, ParleyJson.object().put("modified", f.lastModified()).build());
	}

	private void search(Context c, JsonValue b) throws IOException, ApiException {
		Volume v = c.volume(str(b, "v", null));
		String path = Paths.clean(str(b, "path", "/"));
		FileSource folder = existing(v, path);
		FileSearch s = new FileSearch();
		s.name = str(b, "name", "");
		s.caseSensitive = flag(b, "caseSensitive");
		s.type = str(b, "type", "");
		s.content = str(b, "content", "");
		try {
			s.sizeOp = FileSearch.Operator.of(str(b, "sizeOp", ""));
			s.dateOp = FileSearch.Operator.of(str(b, "dateOp", ""));
		} catch (IllegalArgumentException e) {
			throw new ApiException(400, "Not a way to compare");
		}
		s.size1 = num(b, "size1", 0);
		s.size2 = num(b, "size2", 0);
		s.date1 = num(b, "date1", 0);
		s.date2 = num(b, "date2", 0);
		s.limit = settings.getSearchLimit();
		s.deadline = System.currentTimeMillis()+settings.getSearchSeconds()*1000L;
		s.run(folder, path);
		JsonArrayBuilder hits = ParleyJson.array();
		for(FileSearch.Hit h : s.hits) {
			JsonObjectBuilder e = ParleyJson.object().put("path", h.path);
			JsonValue en = entry(h.file);
			e.put("name", en.get("name").string()).put("kind", en.get("kind").string()).put("link", en.get("link").bool())
				.put("size", en.get("size").toLong()).put("modified", en.get("modified").toLong());
			hits.add(e.build());
		}
		send(c.resp, 200, ParleyJson.object().put("hits", hits.build()).put("truncated", s.truncated).put("timedOut", s.timedOut)
				.put("scanned", s.scanned).build());
	}

	private void connect(Context c) throws IOException, ApiException {
		ConnectPolicy policy = c.access.getConnectPolicy();
		if( policy == null ) {
			throw new ApiException(403, "You may not connect to other file systems here");
		}
		JsonValue b = c.body();
		String scheme = str(b, "scheme", "");
		if( !policy.getSchemes().contains(scheme) ) {
			throw new ApiException(400, "Not a kind of connection offered here: "+scheme);
		}
		ViewerState state = c.state();
		if( state.count() >= settings.getMaxConnections() ) {
			throw new ApiException(400, "There are "+settings.getMaxConnections()+" connections open: close one first");
		}
		String host = str(b, "host", "").trim();
		if( host.isEmpty() ) {
			throw new ApiException(400, "Say which server");
		}
		String password = str(b, "password", null);
		char[] secret = password == null ? null : password.toCharArray();
		byte[] key = privateKey(c, policy, scheme, b);
		FileConnection connection;
		try {
			connection = policy.connect(scheme, host, (int) num(b, "port", 0), str(b, "user", null), secret, key, str(b, "path", null));
		} catch (UntrustedHostKeyException e) {
			// (the page asks the user about the key, then connects again)
			throw new ApiException(409, message(e), ParleyJson.object().put("error", message(e)).put("hostKey", true).build());
		} finally {
			if( secret != null ) {
				Arrays.fill(secret, '\0');
			}
			if( key != null ) {
				Arrays.fill(key, (byte) 0);
			}
		}
		String user = str(b, "user", "");
		String name = str(b, "name", "");
		if( name.isEmpty() ) {
			name = (user.isEmpty() ? "" : user+"@")+host;
		}
		Volume v = state.add(name, connection);
		if( v == null ) {
			throw new ApiException(401, "Your session has ended");
		}
		send(c.resp, 200, ParleyJson.object().put("id", v.id).put("name", v.name).build());
	}

	/** the longest private key file taken (a key is a few KB) */
	private static final int MAX_KEY_BYTES = 64*1024;

	/**
	 * The private key the user logs in with: "auth" is "key" (the text sent with the request), "keyfile" (a file in the
	 * user's own files, read through the first of their own file systems) or anything else for none (the password).
	 *
	 * @return the key file's bytes, or null for a password login
	 */
	private byte[] privateKey(Context c, ConnectPolicy policy, String scheme, JsonValue b) throws IOException, ApiException {
		String auth = str(b, "auth", "password");
		if( !"key".equals(auth) && !"keyfile".equals(auth) ) {
			return null;
		}
		if( !policy.offersKeys(scheme) ) {
			throw new ApiException(400, "Logging in with a key is not offered for "+scheme);
		}
		byte[] ret;
		if( "key".equals(auth) ) {
			String text = str(b, "key", "");
			ret = text.getBytes(StandardCharsets.UTF_8);
		} else {
			String keyPath = str(b, "keyPath", "").trim();
			if( keyPath.isEmpty() ) {
				throw new ApiException(400, "Say where the key file is in your files");
			}
			Volume own = null;
			for(Volume v : c.volumes().values()) {
				if( !v.isRemote() ) {
					own = v;
					break;
				}
			}
			if( own == null ) {
				throw new ApiException(400, "You have no files here to keep a key in");
			}
			FileSource f = existing(own, Paths.clean(keyPath));
			try {
				ret = FileOperations.readText(f, MAX_KEY_BYTES).text.getBytes(StandardCharsets.UTF_8);
			} catch (FileOperations.NotText e) {
				throw new ApiException(400, f.getName()+" is not a private key file");
			}
		}
		String head = new String(ret, StandardCharsets.UTF_8);
		if( ret.length == 0 || ret.length > MAX_KEY_BYTES || !head.trim().startsWith("-----BEGIN ") ) {
			Arrays.fill(ret, (byte) 0);
			throw new ApiException(400, "That is not a private key (a text file that starts with -----BEGIN ... PRIVATE KEY-----)");
		}
		return ret;
	}

	/** the key a server offers (trust = false), or trusting it (trust = true) once the user has compared the fingerprint */
	private void hostKey(Context c, boolean trust) throws IOException, ApiException {
		ConnectPolicy policy = c.access.getConnectPolicy();
		if( policy == null ) {
			throw new ApiException(403, "You may not connect to other file systems here");
		}
		JsonValue b = c.body();
		String scheme = str(b, "scheme", "");
		if( !policy.getSchemes().contains(scheme) ) {
			throw new ApiException(400, "Not a kind of connection offered here: "+scheme);
		}
		String host = str(b, "host", "").trim();
		if( host.isEmpty() ) {
			throw new ApiException(400, "Say which server");
		}
		int port = (int) num(b, "port", 0);
		if( trust ) {
			String fingerprint = str(b, "fingerprint", "");
			if( fingerprint.isEmpty() ) {
				throw new ApiException(400, "Say which fingerprint you were shown");
			}
			policy.trustHostKey(scheme, host, port, fingerprint);
			send(c.resp, 200, ParleyJson.object().put("trusted", true).build());
			return;
		}
		HostKeyOffer offer = policy.fetchHostKey(scheme, host, port);
		if( offer == null ) {
			throw new ApiException(400, "A "+scheme+" server has no key to trust");
		}
		send(c.resp, 200, ParleyJson.object().put("host", offer.getHost()).put("port", offer.getPort()).put("type", offer.getType())
				.put("fingerprint", offer.getFingerprint()).put("state", offer.getState().name().toLowerCase(Locale.ROOT)).build());
	}

	private void addFavorite(Context c, JsonValue b) throws IOException, ApiException {
		FavoritesStore store = c.access.getFavoritesStore();
		if( store == null ) {
			throw new ApiException(404, "There are no favorites here");
		}
		String name = str(b, "name", "").trim();
		if( name.isEmpty() || name.length() > 100 ) {
			throw new ApiException(400, "A favorite needs a name of up to 100 characters");
		}
		Volume v = c.volume(str(b, "v", null));
		String path = Paths.clean(str(b, "path", "/"));
		JsonValue place;
		if( v.isRemote() ) {
			// (the connection's own host, user and kind, from what the page says it connected to: no secret is kept)
			String scheme = str(b, "scheme", "");
			ConnectPolicy policy = c.access.getConnectPolicy();
			if( policy == null || !policy.getSchemes().contains(scheme) ) {
				throw new ApiException(400, "That connection can't be a favorite");
			}
			// (how the user logs in is kept, never a password or a key: a key from the user's computer is chosen again)
			String auth = str(b, "auth", "password");
			String keyPath = str(b, "keyPath", "").trim();
			if( !policy.offersKeys(scheme) ) {
				auth = "password";
			}
			if( "keyfile".equals(auth) && (keyPath.isEmpty() || keyPath.length() > 500) ) {
				throw new ApiException(400, "Say where the key file is in your files");
			}
			place = Favorites.connectionPlace(name, scheme, str(b, "host", ""), (int) num(b, "port", 0), str(b, "user", ""), path, auth, keyPath);
		} else {
			place = Favorites.rootPlace(name, v.name, path);
		}
		new Favorites(store).put(name, place);
		send(c.resp, 200, ok());
	}
}
