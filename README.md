# parley-files-viewer-web

The [Parley Files viewer](https://github.com/parley-project/parley-files-viewer) in a browser, as a **component a web
application plugs in**: a servlet API over the file systems the host gives each user, and a page with the look of
parley-mail-web and parley-fsh-web (`parley-brand`). It is a jar, not a war: it has no login, no user registry and no data
store of its own. The host (parley-fsh-web, parley-mail-web, your own application) decides who may use it and what each
user sees.

**An example of what Parley can help you build.** Like the Swing viewer it is an application part, not part of the Parley
library, so it is not in parley-bom.

- Java 11 or later; Tomcat 10.1 or later (Jakarta Servlet 6)
- Built on parley-files (FileSource), parley-files-archive (expand), parley-json-api and parley-brand

## What it does

What the Swing viewer does, as far as a browser can:

- a tree of folders and a table of files; sort by name, date, kind or size; hidden files hidden or shown; select with Shift and Ctrl
- new folder, new file, rename, delete (with a question), cut, copy and paste (a name already there asks: replace, keep both, skip),
  drag a row onto a folder to move it
- upload (a button, or drop files on the table); download (a folder or several files as a zip)
- view an image; edit a text file (UTF-8; if someone else changes it while it is open, saving says so first)
- compress to zip; expand zip, tar, tar.gz ...
- search below a folder: name (`*` and `?`), kind, size, date, the text a file holds
- properties, Favorites, hidden files (Go menu); the page takes the host's Parley look (theme, fonts) and has no Look & feel button of its own
- Connect to a server (ftp, sftp, webdav ...), **only if the host allows it**

Left out, because they are for a desktop: Open With, Terminal, Print, the start directory.

## Plugging it in

In the host's `ServletContextListener` (or a `ServletContainerInitializer`):

```java
FilesViewerWeb.install(context, request -> {
    HttpSession session = request.getSession(false);
    if( session == null || session.getAttribute("user") == null ) {
        return null;                       // not logged in: the viewer answers 401
    }
    return new MyFilesAccess(session);      // who, the CSRF token, and what this user sees
});
```

That adds the API at `<context path>/files/api/` (the path is the `parley.files.web.path` setting). The page is in this jar:

- `parley-files/viewer.html` is a page of its own (it needs the host's login to have happened already), or
- put the viewer in a page of the host's:

```html
<link rel="stylesheet" href="parley-look/look.css">
<link rel="stylesheet" href="parley-files/viewer.css">
<div id="files" style="height: 100%"></div>
<script src="parley-look/look.js"></script>
<script src="parley-files/viewer.js"></script>
<script>ParleyFilesViewer.mount(document.getElementById('files'), { api: 'files/api/', loginUrl: '/' });</script>
```

(`parley-look/` comes from parley-brand, which the host already has if it has the Parley look. A page that sets a
Content-Security-Policy needs `default-src 'self'`, `style-src 'self' 'unsafe-inline'`, `img-src 'self' data:` and
`connect-src 'self'`.)

### What the host supplies (`FilesAccess`)

| method | meaning |
|---|---|
| `getUser()` | the name shown in the page |
| `getCsrfToken()` | the login session's CSRF token; every change must send it in `X-Files-Csrf` |
| `getRoots()` | the user's file systems, each a `FileRoot(name, FileSource top, readOnly)`. For the same view the FTP server gives a user, the user's folder in the FTP area as a `ConfinedFileSource` (see `parley-files`' `ConfinedFileSourceFactory`) |
| `getConnectPolicy()` | the rule for Connect (the protocols, the hosts, how a server's key is trusted), or `null`: **no Connect (the default)** |
| `getSettingsFolder()` | a folder only this user can reach, where Favorites are kept, or `null`: no Favorites |

The viewer never leaves the top of a `FileRoot`: each path from the browser is resolved one name at a time, and `..` or a
name with a separator is refused. Confining a user to a folder is the host's `FileSource`'s job (`ConfinedFileSource`); the
viewer does not copy the FTP server's rules for finding a user's folder.

### Choosing a file

A host that wants the user to pick a file (a key store for a setting, say) passes `pick` to `mount`:

```js
ParleyFilesViewer.mount(el, { api: 'files/api/', pick: function (root, path) { /* root is the file system's name */ } });
```

The page then has a Choose button, on when one file is selected. Everything else (browse, upload ...) works as before.

## Settings

Context parameters, else system properties, named `parley.files.web.NAME` (or `ViewerSettings` in code):

| name | meaning | default |
|---|---|---|
| `path` | where the API is: `<path>/api/` | `/files` |
| `maxUploadMb` | the most in one uploaded file, and in what expanding an archive writes (0: no limit) | 2048 |
| `maxEditKb` | the biggest text file the page opens | 1024 |
| `searchLimit` | the most files a search lists | 500 |
| `searchSeconds` | the most seconds a search runs | 30 |
| `maxConnections` | the most connections a login session has open | 5 |
| `origins` | extra origins (besides the page's own) that may make a change, comma separated | none |

## The API

JSON at `<path>/api/<action>`. Reading is GET (the session cookie is enough): `session`, `list`, `properties`, `text`,
`download`, `view`, `zip`, `favorites`. Changing is POST (PUT for `upload`) and needs the header `X-Files-Web: 1`, the header
`X-Files-Csrf`, and the page's own origin: `upload`, `mkdir`, `newfile`, `rename`, `delete`, `copy`, `move`, `save`, `search`,
`compress`, `expand`, `connect`, `disconnect`, `favorites/add`, `favorites/remove`. An error is
`{"error": "..."}` with a status (401 not logged in, 403 not allowed, 404, 409 a clash: `{"conflicts": [...]}`).

## Safety

- The host's login decides who is asking; with no login every request is 401.
- A change needs the headers a form on another site can't send, the session's CSRF token and the page's own origin.
- A user's paths stay below the top of their file system; read-only file systems are not changed.
- Downloads are `attachment`, with `nosniff`; only images and text are shown in place, with `Content-Security-Policy: sandbox`
  (never svg or html as markup).
- An upload is written under a temporary name and renamed, so a failed upload leaves nothing half written.
- Connect is off unless the host's `FilesAccess` gives a `ConnectPolicy`; the web server opens the connection, so the host
  must decide which hosts a user may reach. The viewer never keeps a password and closes a connection when the login
  session ends.
- An ssh server's key: `ConnectPolicy.connect` throws `UntrustedHostKeyException` when the key isn't one the host trusts;
  the page then asks `fetchHostKey` (the action `hostkey`) for the key, shows its fingerprint, and on Trust calls
  `trustHostKey` (the action `trust`) and connects again. The host fetches the key again in `trustHostKey` and adds it
  only if the fingerprint is the one the user was shown; a changed key is reported, never replaced.
- A private key login: where `ConnectPolicy.offersKeys(scheme)` is true (the session lists these as `keySchemes`), the
  action `connect` takes `auth` = `key` with `key` (the text of the key file) or `auth` = `keyfile` with `keyPath` (a file
  in the user's own files, the first file system that is not a connection). The viewer checks that the text starts like
  a key file (`-----BEGIN `, at most 64 KB), passes the bytes to `connect(..., byte[] privateKey, ...)` and clears them
  afterwards; it never keeps or logs a key.

## Building and trying it

```
mvn package          # target/parley-files-viewer-web-2.0.1-SNAPSHOT.jar
mvn test             # the file operations, and the API through an embedded Tomcat
```

`DevServer` (in the tests) runs the viewer alone over a folder of sample files: run it from the IDE and open
http://127.0.0.1:8099/parley-files/viewer.html.
