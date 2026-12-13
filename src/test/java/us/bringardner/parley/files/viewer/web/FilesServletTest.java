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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.webresources.TomcatURLStreamHandlerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.servlet.http.HttpServletRequest;
import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.tree.ConfinedFileSourceFactory;
import us.bringardner.parley.json.JsonValue;
import us.bringardner.parley.json.ParleyJson;

/** The API, through a real servlet container: login, the checks on a change, and the actions. */
public class FilesServletTest {

	private static final String TOKEN = "test-token-1234567890";

	@TempDir
	File temp;

	private Tomcat tomcat;
	private HttpClient client;
	private int port;
	private File home;
	private volatile boolean connectOpened;
	private volatile boolean connectClosed;
	private volatile boolean keyTrusted;
	private volatile String keySeen;
	/** each user's favorites as a host keeps them: a text for each name (as one registry attribute each) */
	private final java.util.Map<String, java.util.Map<String, String>> favorites = new java.util.concurrent.ConcurrentHashMap<>();

	/** the host: anyone with the header X-Test-User is logged in; "guest" gets a read-only view */
	private FilesAccess accessOf(HttpServletRequest req) {
		String who = req.getHeader("X-Test-User");
		if( who == null ) {
			return null;
		}
		return new FilesAccess() {
			@Override
			public String getUser() {
				return who;
			}

			@Override
			public String getCsrfToken() {
				return TOKEN;
			}

			@Override
			public List<FileRoot> getRoots() {
				try {
					FileSource root = new ConfinedFileSourceFactory(FileSource.of(home)).createFileSource("/");
					return Collections.singletonList(new FileRoot("Files", root, who.equals("guest")));
				} catch (IOException e) {
					throw new IllegalStateException(e);
				}
			}

			@Override
			public FavoritesStore getFavoritesStore() {
				if( who.equals("guest") ) {
					return null;
				}
				java.util.Map<String, String> mine = favorites.computeIfAbsent(who, k -> new java.util.concurrent.ConcurrentHashMap<>());
				return new FavoritesStore() {
					@Override
					public List<String> load() {
						return new java.util.ArrayList<>(mine.values());
					}

					@Override
					public void save(String name, String place) {
						mine.put(name, place);
					}

					@Override
					public boolean remove(String name) {
						return mine.remove(name) != null;
					}
				};
			}

			@Override
			public ConnectPolicy getConnectPolicy() {
				if( !who.equals("admin") ) {
					return null;
				}
				return new ConnectPolicy() {
					@Override
					public List<String> getSchemes() {
						return Arrays.asList("ftp", "sftp");
					}

					@Override
					public HostKeyOffer fetchHostKey(String scheme, String host, int hostPort) throws IOException {
						if( !scheme.equals("sftp") ) {
							return null;
						}
						return new HostKeyOffer(host, hostPort == 0 ? 22 : hostPort, "ssh-ed25519", "SHA256:abc123",
								keyTrusted ? HostKeyOffer.State.TRUSTED : HostKeyOffer.State.UNKNOWN);
					}

					@Override
					public void trustHostKey(String scheme, String host, int hostPort, String fingerprint) throws IOException {
						if( !fingerprint.equals("SHA256:abc123") ) {
							throw new IOException("The key of "+host+" is not the one you were shown");
						}
						keyTrusted = true;
					}

					@Override
					public boolean offersKeys(String scheme) {
						return scheme.equals("sftp");
					}

					@Override
					public FileConnection connect(String scheme, String host, int hostPort, String user, char[] password, byte[] privateKey, String path) throws IOException {
						keySeen = privateKey == null ? null : new String(privateKey, StandardCharsets.UTF_8);
						return connect(scheme, host, hostPort, user, password, path);
					}

					@Override
					public FileConnection connect(String scheme, String host, int hostPort, String user, char[] password, String path) throws IOException {
						if( scheme.equals("sftp") && host.equals("ssh.example") && !keyTrusted ) {
							throw new UntrustedHostKeyException("The host key of "+host+" isn't trusted");
						}
						if( !host.equals("good.example") && !host.equals("ssh.example") ) {
							throw new IOException("Not a server you may use");
						}
						connectOpened = true;
						File other = new File(temp, "other");
						other.mkdirs();
						return new FileConnection(new ConfinedFileSourceFactory(FileSource.of(other)).createFileSource("/"), () -> connectClosed = true);
					}
				};
			}
		};
	}

	@BeforeEach
	public void start() throws Exception {
		// Parley's file sources install the JVM's one URL handler factory (FileOperationsTest may have run first),
		// so Tomcat must not try to register its own
		TomcatURLStreamHandlerFactory.disable();
		home = new File(temp, "home");
		assertTrue(home.mkdirs());
		Files.write(new File(home, "a.txt").toPath(), "alpha".getBytes(StandardCharsets.UTF_8));
		assertTrue(new File(home, "docs").mkdirs());
		Files.write(new File(home, "docs/c.txt").toPath(), "gamma".getBytes(StandardCharsets.UTF_8));
		Files.write(new File(temp, "secret.txt").toPath(), "secret".getBytes(StandardCharsets.UTF_8));

		tomcat = new Tomcat();
		tomcat.setBaseDir(new File(temp, "tomcat").getAbsolutePath());
		Connector connector = new Connector();
		connector.setPort(0);
		connector.setProperty("address", "127.0.0.1");
		tomcat.setConnector(connector);
		Context context = tomcat.addContext("", new File(temp, "webapp").getAbsolutePath());
		new File(temp, "webapp").mkdirs();
		// (as a host does it: when its web application starts)
		context.addServletContainerInitializer((classes, servletContext) ->
			FilesViewerWeb.install(servletContext, this::accessOf, new ViewerSettings().setMaxUploadMb(1).setMaxEditKb(16)), null);
		tomcat.start();
		port = connector.getLocalPort();
		client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
	}

	@AfterEach
	public void stop() throws Exception {
		if( tomcat != null ) {
			tomcat.stop();
			tomcat.destroy();
		}
	}

	private HttpRequest.Builder req(String action, String user, boolean change) {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/files/api/"+action));
		if( user != null ) {
			b.header("X-Test-User", user);
		}
		if( change ) {
			b.header("X-Files-Web", "1").header("X-Files-Csrf", TOKEN);
		}
		return b;
	}

	private HttpResponse<String> get(String action, String user) throws Exception {
		return client.send(req(action, user, false).GET().build(), BodyHandlers.ofString());
	}

	private HttpResponse<String> post(String action, String user, String json) throws Exception {
		return client.send(req(action, user, true).header("Content-Type", "application/json").POST(BodyPublishers.ofString(json)).build(), BodyHandlers.ofString());
	}

	private static JsonValue json(HttpResponse<String> r) throws IOException {
		return ParleyJson.parse(new java.io.ByteArrayInputStream(r.body().getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	public void nobodyLoggedInGets401() throws Exception {
		assertEquals(401, get("session", null).statusCode());
		assertEquals(401, post("mkdir", null, "{}").statusCode());
	}

	@Test
	public void theSessionNamesTheUserAndHerFileSystems() throws Exception {
		HttpResponse<String> r = get("session", "tony");
		assertEquals(200, r.statusCode());
		JsonValue s = json(r);
		assertEquals("tony", s.get("user").string());
		assertEquals(TOKEN, s.get("csrf").string());
		assertFalse(s.get("canConnect").bool());
		assertEquals("Files", s.get("volumes").element(0).get("name").string());
		assertEquals("r0", s.get("volumes").element(0).get("id").string());
	}

	@Test
	public void listsAFolderAndReadsAFile() throws Exception {
		JsonValue list = json(get("list?v=r0&path=/", "tony"));
		assertEquals("docs", list.get("entries").element(0).get("name").string());
		assertEquals("folder", list.get("entries").element(0).get("kind").string());
		assertEquals("a.txt", list.get("entries").element(1).get("name").string());
		HttpResponse<String> download = get("download?v=r0&path=/docs/c.txt", "tony");
		assertEquals("gamma", download.body());
		assertTrue(download.headers().firstValue("Content-Disposition").get().startsWith("attachment;"));
		assertEquals("nosniff", download.headers().firstValue("X-Content-Type-Options").get());
		HttpResponse<String> view = get("view?v=r0&path=/a.txt", "tony");
		assertTrue(view.headers().firstValue("Content-Type").get().startsWith("text/plain"));
		assertTrue(view.headers().firstValue("Content-Security-Policy").get().startsWith("sandbox"));
		assertEquals(400, get("view?v=r0&path=/docs", "tony").statusCode(), "folders can't be viewed");
	}

	@Test
	public void aPdfIsShownByTheBrowsersOwnViewer() throws Exception {
		Files.write(new File(home, "doc.pdf").toPath(), "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8));
		HttpResponse<String> view = get("view?v=r0&path=/doc.pdf", "tony");
		assertEquals(200, view.statusCode());
		assertEquals("application/pdf", view.headers().firstValue("Content-Type").get());
		assertTrue(view.headers().firstValue("Content-Disposition").get().startsWith("inline;"));
		String csp = view.headers().firstValue("Content-Security-Policy").get();
		assertFalse(csp.contains("sandbox"), "a sandboxed page is not shown by the PDF viewer");
		assertTrue(csp.contains("default-src 'none'"), "nothing from the file can load or run anything");
	}

	@Test
	public void aFileThatIsNotTextIsRefusedAs415SoThePageCanOfferToDownloadIt() throws Exception {
		Files.write(new File(home, "data.bin").toPath(), new byte[] { 0, 1, 2, (byte) 0xff, 0 });
		HttpResponse<String> r = get("text?v=r0&path=/data.bin", "tony");
		assertEquals(415, r.statusCode());
		assertTrue(r.body().contains("data.bin"));
		assertEquals(200, get("text?v=r0&path=/a.txt", "tony").statusCode());
		assertEquals(404, get("text?v=r0&path=/missing.txt", "tony").statusCode());
	}

	@Test
	public void aServerWhoseKeyIsNotTrustedIsConnectedAfterTheUserTrustsTheKey() throws Exception {
		String ssh = "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"user\":\"u\",\"password\":\"p\"}";
		HttpResponse<String> first = post("connect", "admin", ssh);
		assertEquals(409, first.statusCode());
		assertTrue(json(first).get("hostKey").bool(), "the page is told to ask about the key");
		JsonValue offer = json(post("hostkey", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\"}"));
		assertEquals("SHA256:abc123", offer.get("fingerprint").string());
		assertEquals("unknown", offer.get("state").string());
		assertEquals(22L, offer.get("port").toLong());
		assertEquals(400, post("trust", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"fingerprint\":\"SHA256:other\"}").statusCode(),
				"a fingerprint that was not shown is refused");
		assertEquals(409, post("connect", "admin", ssh).statusCode(), "still not trusted");
		assertEquals(200, post("trust", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"fingerprint\":\"SHA256:abc123\"}").statusCode());
		HttpResponse<String> ok = post("connect", "admin", ssh);
		assertEquals(200, ok.statusCode());
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+json(ok).get("id").string()+"\"}").statusCode());
		assertEquals(400, post("hostkey", "admin", "{\"scheme\":\"ftp\",\"host\":\"good.example\"}").statusCode(), "ftp has no key");
		assertEquals(403, post("hostkey", "tony", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\"}").statusCode(), "no Connect, no key lookup");
		assertEquals(403, post("trust", "tony", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"fingerprint\":\"SHA256:abc123\"}").statusCode());
	}

	@Test
	public void nothingLeadsOutOfTheTopFolder() throws Exception {
		assertEquals(400, get("download?v=r0&path=/../secret.txt", "tony").statusCode());
		assertEquals(400, get("list?v=r0&path=/docs/../..", "tony").statusCode());
		assertEquals(404, get("download?v=nope&path=/a.txt", "tony").statusCode());
		assertEquals(400, post("mkdir", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"../x\"}").statusCode());
		assertFalse(new File(temp, "x").exists());
	}

	@Test
	public void aChangeNeedsTheHeadersTheTokenAndTheSameOrigin() throws Exception {
		String body = "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"made\"}";
		HttpResponse<String> noHeaders = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/files/api/mkdir"))
				.header("X-Test-User", "tony").POST(BodyPublishers.ofString(body)).build(), BodyHandlers.ofString());
		assertEquals(403, noHeaders.statusCode());
		HttpResponse<String> wrongToken = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/files/api/mkdir"))
				.header("X-Test-User", "tony").header("X-Files-Web", "1").header("X-Files-Csrf", "wrong").POST(BodyPublishers.ofString(body)).build(), BodyHandlers.ofString());
		assertEquals(403, wrongToken.statusCode());
		assertFalse(new File(home, "made").exists());
		assertEquals(200, post("mkdir", "tony", body).statusCode());
		assertTrue(new File(home, "made").isDirectory());
	}

	@Test
	public void theOriginMustNameThisSite() throws Exception {
		// (a browser sends the Origin of the page with every change: the site's own is accepted, another site's is not)
		String url = "http://127.0.0.1:"+port+"/files/api/mkdir";
		String own = "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"own\"}";
		HttpResponse<String> other = client.send(req("mkdir", "tony", true).header("Origin", "http://evil.example")
				.header("Content-Type", "application/json").POST(BodyPublishers.ofString(own)).build(), BodyHandlers.ofString());
		assertEquals(403, other.statusCode());
		assertFalse(new File(home, "own").exists());
		HttpResponse<String> same = client.send(req("mkdir", "tony", true).header("Origin", "http://127.0.0.1:"+port)
				.header("Content-Type", "application/json").POST(BodyPublishers.ofString(own)).build(), BodyHandlers.ofString());
		assertEquals(200, same.statusCode(), url);
		assertTrue(new File(home, "own").isDirectory());
	}

	@Test
	public void filesAreMadeRenamedCopiedMovedAndDeleted() throws Exception {
		assertEquals(200, post("newfile", "tony", "{\"v\":\"r0\",\"path\":\"/docs\",\"name\":\"n.txt\"}").statusCode());
		assertEquals(200, post("rename", "tony", "{\"v\":\"r0\",\"path\":\"/docs\",\"from\":\"n.txt\",\"to\":\"m.txt\"}").statusCode());
		assertTrue(new File(home, "docs/m.txt").exists());
		// a copy over a name that is there asks first
		HttpResponse<String> clash = post("copy", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"a.txt\"],\"toV\":\"r0\",\"toPath\":\"/\"}");
		assertEquals(409, clash.statusCode());
		assertEquals("a.txt", json(clash).get("conflicts").element(0).string());
		assertEquals(200, post("copy", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"a.txt\"],\"toV\":\"r0\",\"toPath\":\"/\",\"conflict\":\"rename\"}").statusCode());
		assertTrue(new File(home, "a 2.txt").exists());
		assertEquals(200, post("move", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"a 2.txt\"],\"toV\":\"r0\",\"toPath\":\"/docs\"}").statusCode());
		assertTrue(new File(home, "docs/a 2.txt").exists());
		assertEquals(400, post("move", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"docs\"],\"toV\":\"r0\",\"toPath\":\"/docs\"}").statusCode(), "a folder into itself");
		JsonValue deleted = json(post("delete", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"docs\"]}"));
		assertEquals(4, deleted.get("deleted").toInt());
		assertFalse(new File(home, "docs").exists());
		assertTrue(new File(temp, "secret.txt").exists());
	}

	@Test
	public void uploadsAndRefusesToWriteOverWithoutBeingTold() throws Exception {
		HttpResponse<String> up = client.send(req("upload?v=r0&path=/docs&name=up.txt", "tony", true).PUT(BodyPublishers.ofString("uploaded")).build(), BodyHandlers.ofString());
		assertEquals(200, up.statusCode());
		assertEquals("uploaded", Files.readString(new File(home, "docs/up.txt").toPath()));
		HttpResponse<String> again = client.send(req("upload?v=r0&path=/docs&name=up.txt", "tony", true).PUT(BodyPublishers.ofString("two")).build(), BodyHandlers.ofString());
		assertEquals(409, again.statusCode());
		assertEquals("uploaded", Files.readString(new File(home, "docs/up.txt").toPath()));
		HttpResponse<String> over = client.send(req("upload?v=r0&path=/docs&name=up.txt&overwrite=1", "tony", true).PUT(BodyPublishers.ofString("two")).build(), BodyHandlers.ofString());
		assertEquals(200, over.statusCode());
		assertEquals("two", Files.readString(new File(home, "docs/up.txt").toPath()));
		byte[] big = new byte[1024*1024+10];
		HttpResponse<String> tooBig = client.send(req("upload?v=r0&path=/docs&name=big.bin", "tony", true).PUT(BodyPublishers.ofByteArray(big)).build(), BodyHandlers.ofString());
		assertEquals(413, tooBig.statusCode());
		assertFalse(new File(home, "docs/big.bin").exists());
		String[] left = new File(home, "docs").list((d, n) -> n.startsWith(".uploading-"));
		assertEquals(0, left.length, "no half written file is left");
	}

	@Test
	public void aReadOnlyFileSystemIsNotChanged() throws Exception {
		assertEquals(403, post("mkdir", "guest", "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"x\"}").statusCode());
		assertEquals(403, post("delete", "guest", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"a.txt\"]}").statusCode());
		assertEquals(403, post("save", "guest", "{\"v\":\"r0\",\"path\":\"/a.txt\",\"text\":\"x\"}").statusCode());
		assertTrue(new File(home, "a.txt").exists());
		assertEquals("alpha", Files.readString(new File(home, "a.txt").toPath()));
		assertEquals(200, get("download?v=r0&path=/a.txt", "guest").statusCode());
	}

	@Test
	public void editsTextAndNoticesSomeoneElsesChange() throws Exception {
		JsonValue t = json(get("text?v=r0&path=/a.txt", "tony"));
		assertEquals("alpha", t.get("text").string());
		long modified = t.get("modified").toLong();
		assertEquals(200, post("save", "tony", "{\"v\":\"r0\",\"path\":\"/a.txt\",\"text\":\"beta\",\"modified\":"+modified+"}").statusCode());
		assertEquals("beta", Files.readString(new File(home, "a.txt").toPath()));
		new File(home, "a.txt").setLastModified(modified + 120_000);
		HttpResponse<String> changed = post("save", "tony", "{\"v\":\"r0\",\"path\":\"/a.txt\",\"text\":\"mine\",\"modified\":"+modified+"}");
		assertEquals(409, changed.statusCode());
		assertTrue(json(changed).get("changed").bool());
		assertEquals("beta", Files.readString(new File(home, "a.txt").toPath()));
		assertEquals(200, post("save", "tony", "{\"v\":\"r0\",\"path\":\"/a.txt\",\"text\":\"mine\",\"force\":true}").statusCode());
		assertEquals(413, post("save", "tony", "{\"v\":\"r0\",\"path\":\"/a.txt\",\"text\":\""+"x".repeat(17*1024)+"\"}").statusCode());
	}

	@Test
	public void searchesZipsAndExpands() throws Exception {
		JsonValue found = json(post("search", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"*.txt\"}"));
		assertEquals(2, found.get("hits").elements().size());
		HttpResponse<byte[]> zip = client.send(req("zip?v=r0&path=/&n=docs", "tony", false).GET().build(), BodyHandlers.ofByteArray());
		assertEquals(200, zip.statusCode());
		assertEquals("application/zip", zip.headers().firstValue("Content-Type").get());
		assertTrue(zip.body().length > 20);
		assertEquals(200, post("compress", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"names\":[\"docs\"]}").statusCode());
		assertTrue(new File(home, "docs.zip").exists());
		JsonValue made = json(post("expand", "tony", "{\"v\":\"r0\",\"path\":\"/\",\"name\":\"docs.zip\"}"));
		assertEquals("docs 2", made.get("name").string());
		assertEquals("gamma", Files.readString(new File(home, "docs 2/docs/c.txt").toPath()));
	}

	@Test
	public void connectIsOffUnlessTheHostAllowsIt() throws Exception {
		assertEquals(403, post("connect", "tony", "{\"scheme\":\"ftp\",\"host\":\"good.example\"}").statusCode());
		assertFalse(connectOpened);
		assertTrue(json(get("session", "admin")).get("canConnect").bool());
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"nfs\",\"host\":\"good.example\"}").statusCode(), "a kind the host doesn't offer");
		HttpResponse<String> bad = post("connect", "admin", "{\"scheme\":\"ftp\",\"host\":\"bad.example\"}");
		assertEquals(400, bad.statusCode());
		assertEquals("Not a server you may use", json(bad).get("error").string());
		HttpResponse<String> ok = post("connect", "admin", "{\"scheme\":\"ftp\",\"host\":\"good.example\",\"user\":\"u\",\"password\":\"p\"}");
		assertEquals(200, ok.statusCode());
		String id = json(ok).get("id").string();
		assertNotNull(id);
		assertEquals(200, get("list?v="+id+"&path=/", "admin").statusCode());
		assertEquals(2, json(get("session", "admin")).get("volumes").elements().size());
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+id+"\"}").statusCode());
		assertTrue(connectClosed, "the host's connection is closed");
		assertEquals(404, get("list?v="+id+"&path=/", "admin").statusCode());
	}

	private static final String KEY = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----\n";

	@Test
	public void aKeyIsGivenToTheHostForTheLoginWhereTheHostOffersKeys() throws Exception {
		keyTrusted = true;
		JsonValue session = json(get("session", "admin"));
		assertEquals(1, session.get("keySchemes").elements().size());
		assertEquals("sftp", session.get("keySchemes").elements().get(0).string());

		// a key chosen on the user's computer: its text comes with the request
		HttpResponse<String> sent = post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"user\":\"u\",\"auth\":\"key\",\"key\":\""+KEY.replace("\n", "\\n")+"\"}");
		assertEquals(200, sent.statusCode());
		assertEquals(KEY, keySeen);
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+json(sent).get("id").string()+"\"}").statusCode());

		// a key kept in the user's own files
		Files.createDirectories(new File(home, "keys").toPath());
		Files.write(new File(home, "keys/id_test").toPath(), KEY.getBytes(StandardCharsets.UTF_8));
		keySeen = null;
		HttpResponse<String> kept = post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"user\":\"u\",\"auth\":\"keyfile\",\"keyPath\":\"/keys/id_test\"}");
		assertEquals(200, kept.statusCode());
		assertEquals(KEY, keySeen);
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+json(kept).get("id").string()+"\"}").statusCode());

		// a password login gives the host no key
		HttpResponse<String> pw = post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"user\":\"u\",\"password\":\"p\"}");
		assertEquals(200, pw.statusCode());
		assertNull(keySeen);
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+json(pw).get("id").string()+"\"}").statusCode());
	}

	@Test
	public void aKeyIsRefusedWhenItIsNotOfferedOrIsNotAKey() throws Exception {
		keyTrusted = true;
		keySeen = null;
		// ftp has no keys
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"ftp\",\"host\":\"good.example\",\"auth\":\"key\",\"key\":\""+KEY.replace("\n", "\\n")+"\"}").statusCode());
		// not a key
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"key\",\"key\":\"hello\"}").statusCode());
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"key\",\"key\":\"\"}").statusCode());
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"keyfile\",\"keyPath\":\"/a.txt\"}").statusCode(), "a file that is not a key");
		assertEquals(400, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"keyfile\",\"keyPath\":\"\"}").statusCode(), "no path");
		// a file that is not there, and one outside the user's files
		assertEquals(404, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"keyfile\",\"keyPath\":\"/nothing\"}").statusCode());
		assertNotEquals(200, post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"keyfile\",\"keyPath\":\"/../secret.txt\"}").statusCode());
		assertNull(keySeen, "the host was never asked to log in");
		// a user who may not connect cannot use a key either
		assertEquals(403, post("connect", "tony", "{\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"key\",\"key\":\""+KEY.replace("\n", "\\n")+"\"}").statusCode());
	}

	@Test
	public void favoritesAreKeptByTheHostsStoreOneForEachNameAndForTheUserAlone() throws Exception {
		assertFalse(json(get("session", "guest")).get("hasFavorites").bool(), "no store, no Favorites");
		assertEquals(404, get("favorites", "guest").statusCode());
		assertTrue(json(get("session", "admin")).get("hasFavorites").bool());

		// a place in the user's own files
		assertEquals(200, post("favorites/add", "admin", "{\"name\":\"docs\",\"v\":\"r0\",\"path\":\"/docs\"}").statusCode());
		// a connection that logs in with a key file in the user's files: the way, not the key
		HttpResponse<String> ssh = post("connect", "admin", "{\"scheme\":\"sftp\",\"host\":\"good.example\",\"user\":\"u\",\"password\":\"pw\"}");
		keyTrusted = true;
		String vol = json(ssh).get("id").string();
		assertEquals(200, post("favorites/add", "admin", "{\"name\":\"prod\",\"v\":\""+vol+"\",\"path\":\"/x\",\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"port\":2222,\"user\":\"u\","
				+ "\"auth\":\"keyfile\",\"keyPath\":\"/.ssh/id_test\",\"password\":\"SECRET\",\"key\":\"SECRETKEY\"}").statusCode());
		assertEquals(2, favorites.get("admin").size(), "one saved text for each name");
		String saved = favorites.get("admin").get("prod");
		assertTrue(saved.contains("keyfile") && saved.contains("/.ssh/id_test") && saved.contains("2222"), saved);
		assertFalse(saved.contains("SECRET"), "no password and no key is kept: "+saved);

		java.util.List<JsonValue> list = json(get("favorites", "admin")).get("favorites").elements();
		assertEquals(2, list.size());
		assertEquals("docs", list.get(0).get("name").string());
		assertEquals("prod", list.get(1).get("name").string());
		assertEquals("keyfile", list.get(1).get("auth").string());

		// the key file's path is needed, and a kind with no keys keeps no way of logging in
		assertEquals(400, post("favorites/add", "admin", "{\"name\":\"bad\",\"v\":\""+vol+"\",\"scheme\":\"sftp\",\"host\":\"ssh.example\",\"auth\":\"keyfile\"}").statusCode());
		assertEquals(200, post("favorites/add", "admin", "{\"name\":\"old\",\"v\":\""+vol+"\",\"scheme\":\"ftp\",\"host\":\"good.example\",\"auth\":\"keyfile\",\"keyPath\":\"/k\"}").statusCode());
		assertFalse(favorites.get("admin").get("old").contains("keyfile"), favorites.get("admin").get("old"));

		// somebody else's list is their own, and something in the store that is not a favorite is left out
		assertEquals(0, json(get("favorites", "tony")).get("favorites").elements().size());
		favorites.get("admin").put("strange", "not json");
		assertEquals(3, json(get("favorites", "admin")).get("favorites").elements().size());

		assertEquals(200, post("favorites/remove", "admin", "{\"name\":\"docs\"}").statusCode());
		assertFalse(favorites.get("admin").containsKey("docs"));
		assertEquals(200, post("disconnect", "admin", "{\"v\":\""+vol+"\"}").statusCode());
	}

	@Test
	public void unknownActionsAreNotFound() throws Exception {
		assertEquals(404, get("nothing", "tony").statusCode());
		assertEquals(404, post("nothing", "tony", "{}").statusCode());
	}
}
