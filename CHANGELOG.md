# Changelog

## parley-files-viewer-web 2.0.1 (unreleased)

### Added (2026-12-18)

- **A host can have the user choose a file.** `ParleyFilesViewer.mount(element, { pick: function (root, path) {...} })` adds a
  Choose button that is on when one file is selected and calls `pick` with the name of the file system and the path of the
  file. Without `pick` the viewer is as it was.

### Fixed (2026-12-12)

- **`FilesServletTest` no longer fails when it runs after `FileOperationsTest`.** Parley's file sources install the JVM's
  one URL handler factory, so Tomcat's own registration failed with "factory already defined" and every test in the class
  stopped in `start()`. The test turns Tomcat's registration off, as `DevServer` does.

### Added (2026-12-11: the first version)

- **The Parley Files viewer in a browser, as a jar a web application plugs in** (`FilesViewerWeb.install(context, host)`):
  the host's login decides who is asking and gives each user the file systems to see (`FilesAccess.getRoots()`); for the
  FTP view, the user's folder in the FTP area, confined, as the FTP server confines it. The viewer has no login, no
  registry and no data store of its own.
- **What the Swing viewer does, as far as a browser can**: a tree of folders and a table (sort, hidden files, select with
  Shift and Ctrl), the path bar, new folder, new file, rename, delete, cut, copy and paste (a name already there asks:
  replace, keep both or skip), drag a row onto a folder to move it, upload (a button, or drop files on the table), download
  (a folder or several files as a zip), view an image, edit a text file (a change made by someone else while it is open is
  noticed), compress to zip and expand (zip, tar, tar.gz ...), search (name with `*` and `?`, kind, size, date, the text a
  file holds), properties, Favorites. The page takes the host's Parley look (theme, fonts); it has no Look & feel button of its own. Open With, Terminal, Print and the start directory are left out: they are for a desktop.
- **Connect to other file systems is off unless the host turns it on** (`FilesAccess.getConnectPolicy()`): the host
  decides the protocols and hosts and opens the connection (`ConnectPolicy`); a connection is closed when the login session
  ends. A favorite never keeps a password.
- **Safe by default**: every path is resolved below the top of the user's file system one name at a time (`..` and names with a
  separator are refused); a change needs the header `X-Files-Web`, the session's CSRF token and the page's own origin; an
  upload is written under another name and renamed; a download is never shown by the browser except images and text, in a
  sandbox; limits on upload size, editable text, search results and time, and connections.
- **The page** is in the jar under `/parley-files/` (`viewer.js`, `viewer.css`, and `viewer.html` for a page of its own), with the
  look of parley-mail-web and parley-fsh-web from parley-brand.
