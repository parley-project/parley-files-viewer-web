package us.bringardner.parley.files.viewer.web;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.apache.catalina.Context;
import org.apache.catalina.WebResourceRoot;
import org.apache.catalina.WebResourceRoot.ResourceSetType;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.webresources.DirResourceSet;
import org.apache.catalina.webresources.JarResourceSet;
import org.apache.catalina.webresources.StandardRoot;

import jakarta.servlet.http.HttpServletRequest;
import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.tree.ConfinedFileSourceFactory;

/**
 * Runs the viewer on its own for a look (run this class from the IDE, or with the test class path) and open
 * http://127.0.0.1:8099/parley-files/viewer.html.
 * Everyone is logged in as "dev", over a folder of sample files in the temp folder. A real host plugs the viewer in with
 * {@link FilesViewerWeb#install}.
 */
public class DevServer {

	public static void main(String[] args) throws Exception {
		// (Parley's file sources have their own URL handlers, so Tomcat may not register its own)
		org.apache.catalina.webresources.TomcatURLStreamHandlerFactory.disable();
		int port = args.length > 0 ? Integer.parseInt(args[0]) : 8099;
		File base = Files.createTempDirectory("parley-files-dev").toFile();
		File home = new File(base, "home");
		sample(home);
		String token = UUID.randomUUID().toString();
		FileSource root = new ConfinedFileSourceFactory(FileSource.of(home)).createFileSource("/");
		// (a made-up sftp server "ssh.example" whose key must be trusted first: to try the Trust dialog)
		boolean[] trusted = { false };
		ConnectPolicy connect = new ConnectPolicy() {
			@Override
			public List<String> getSchemes() {
				return java.util.Arrays.asList("ftp", "sftp");
			}

			@Override
			public boolean offersKeys(String scheme) {
				return scheme.equals("sftp");
			}

			@Override
			public FileConnection connect(String scheme, String host, int port, String user, char[] password, byte[] privateKey, String path) throws java.io.IOException {
				System.out.println("DevServer: " + scheme + " login with " + (privateKey == null ? "a password" : "a key of " + privateKey.length + " bytes"));
				return connect(scheme, host, port, user, password, path);
			}

			@Override
			public FileConnection connect(String scheme, String host, int port, String user, char[] password, String path) throws java.io.IOException {
				if( scheme.equals("sftp") && !trusted[0] ) {
					throw new UntrustedHostKeyException("The key of " + host + " is not trusted yet");
				}
				return new FileConnection(root, null);
			}

			@Override
			public HostKeyOffer fetchHostKey(String scheme, String host, int port) {
				return scheme.equals("sftp") ? new HostKeyOffer(host, port == 0 ? 22 : port, "ssh-ed25519",
						"SHA256:3tYb2kYq0n0XyWfG0Zl5gQe7rYtJfX1m9Ek4s8lHq2A", trusted[0] ? HostKeyOffer.State.TRUSTED : HostKeyOffer.State.UNKNOWN) : null;
			}

			@Override
			public void trustHostKey(String scheme, String host, int port, String fingerprint) {
				trusted[0] = true;
			}
		};
		FilesHost host = (HttpServletRequest req) -> new FilesAccess() {
			@Override
			public String getUser() {
				return "dev";
			}

			@Override
			public String getCsrfToken() {
				return token;
			}

			@Override
			public List<FileRoot> getRoots() {
				return Collections.singletonList(new FileRoot("Files", root, false));
			}

			@Override
			public ConnectPolicy getConnectPolicy() {
				return connect;
			}

			@Override
			public FileSource getSettingsFolder() {
				File f = new File(base, "settings");
				f.mkdirs();
				return FileSource.of(f);
			}
		};

		Tomcat tomcat = new Tomcat();
		tomcat.setBaseDir(new File(base, "tomcat").getAbsolutePath());
		Connector connector = new Connector();
		connector.setPort(port);
		connector.setProperty("address", "127.0.0.1");
		tomcat.setConnector(connector);
		File webapp = new File(base, "webapp");
		webapp.mkdirs();
		Context context = tomcat.addContext("", webapp.getAbsolutePath());
		WebResourceRoot resources = new StandardRoot(context);
		// (what a war gets from the jars in WEB-INF/lib: their META-INF/resources)
		addResources(resources, "META-INF/resources/parley-look/look.js");
		addResources(resources, "META-INF/resources/parley-files/viewer.js");
		context.setResources(resources);
		Tomcat.initWebappDefaults(context);
		context.addServletContainerInitializer((classes, servletContext) -> FilesViewerWeb.install(servletContext, host), null);
		tomcat.start();
		System.out.println("Parley Files viewer: http://127.0.0.1:"+connector.getLocalPort()+"/parley-files/viewer.html");
		tomcat.getServer().await();
	}

	private static void addResources(WebResourceRoot resources, String marker) throws IOException {
		URL url = DevServer.class.getClassLoader().getResource(marker);
		if( url == null ) {
			throw new IOException("Not on the class path: "+marker);
		}
		if( url.getProtocol().equals("jar") ) {
			String jar = url.getPath().substring("file:".length(), url.getPath().indexOf("!/"));
			resources.createWebResourceSet(ResourceSetType.POST, "/", new File(jar).toURI().toURL(), "/META-INF/resources");
		} else {
			File dir = new File(url.getPath()).getParentFile().getParentFile();
			resources.addPostResources(new DirResourceSet(resources, "/", dir.getAbsolutePath(), "/"));
		}
	}

	private static void sample(File home) throws IOException {
		new File(home, "Documents/Notes").mkdirs();
		new File(home, "Pictures").mkdirs();
		write(new File(home, "readme.txt"), "Welcome to Parley Files in a browser.\nEdit this text and save it.\n");
		// (a made-up key file, to try logging in with a key kept in the user's files)
		new File(home, ".ssh").mkdirs();
		write(new File(home, ".ssh/id_test"), "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----\n");
		write(new File(home, "Documents/todo.md"), "# To do\n- try the viewer\n- search for needle\n");
		write(new File(home, "Documents/Notes/ideas.txt"), "the needle in the haystack\n");
		write(new File(home, "Documents/data.csv"), "a,b,c\n1,2,3\n");
		Files.write(new File(home, "Pictures/dot.png").toPath(), java.util.Base64.getDecoder().decode(
				"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="));
	}

	private static void write(File f, String text) throws IOException {
		Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
	}
}
