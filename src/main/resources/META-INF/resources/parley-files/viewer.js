/* The Parley Files viewer in a page.
 *
 *   ParleyFilesViewer.mount(element, { api: 'files/api/', loginUrl: '/', onUnauthorized: function () {} })
 *
 * The host's page loads parley-look/look.js (the Parley look), this file and viewer.css, and gives an element to fill.
 * The API is the FilesServlet of parley-files-viewer-web, which the host plugged in; the host's own login decides who is
 * asking. Everything the server says is put in the page as text, never as markup.
 */
(function (root) {
	'use strict';

	function mount(host, options) {
		options = options || {};
		var base = options.api || 'files/api/';
		var csrf = null;
		var session = null;
		var volume = null;            // the id of the file system shown
		var path = '/';
		var entries = [];             // what the table shows (a folder's listing, or search results)
		var searching = false;
		var selected = {};            // names in the table that are selected
		var anchor = null;
		var sortKey = 'name', sortDir = 1;
		var showHidden = false;      // hidden files (names starting with a dot): off until the user turns them on in the Go menu
		try { showHidden = window.localStorage.getItem('parley.files.hidden') === 'show'; } catch (e) { /* no storage: off */ }
		var clipboard = null;         // { v, path, names, cut }
		var favorites = [];
		var treeCache = {};           // volume + path -> loaded folder names
		var $ = function (sel, el) { return (el || host).querySelector(sel); };

		// ------------------------------------------------------------ look and feel (the host's theme applies; the viewer has no button for it)
		var look = typeof ParleyLook === 'undefined' ? null : ParleyLook;
		if (look) {
			look.init({
				settings: [
					{ key: 'fontSize', label: 'Text size', type: 'number', min: 10, max: 28, step: 1, default: 14,
						apply: function (value) { host.style.setProperty('--pfv-font', value + 'px'); } },
					{ key: 'density', label: 'File list', type: 'choice', default: 'comfortable',
						options: [{ value: 'comfortable', label: 'Comfortable' }, { value: 'compact', label: 'Compact' }],
						apply: function (value) { document.body.classList.toggle('pfv-compact', value === 'compact'); } }
				]
			});
		}

		// ------------------------------------------------------------ DOM helpers
		function el(tag, attrs, kids) {
			var e = document.createElement(tag);
			Object.keys(attrs || {}).forEach(function (k) {
				if (k === 'text') { e.textContent = attrs[k]; }
				else if (k === 'class') { e.className = attrs[k]; }
				else if (k.indexOf('on') === 0) { e.addEventListener(k.substring(2), attrs[k]); }
				else if (attrs[k] === true) { e.setAttribute(k, ''); }
				else if (attrs[k] !== false && attrs[k] != null) { e.setAttribute(k, attrs[k]); }
			});
			[].concat(kids || []).forEach(function (c) { e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
			return e;
		}
		function button(text, onclick, extra) {
			return el('button', Object.assign({ type: 'button', class: 'parley-look-button', text: text, onclick: onclick }, extra || {}));
		}

		host.classList.add('pfv');
		host.innerHTML = '';
		var bar = el('div', { class: 'pfv-bar' });
		var crumbs = el('div', { class: 'pfv-path' });
		var status = el('div', { class: 'pfv-status', role: 'status' });
		var places = el('nav', { class: 'pfv-places', 'aria-label': 'Places' });
		var table = el('table', { class: 'pfv-table' });
		var main = el('section', { class: 'pfv-main', 'aria-label': 'Files', tabindex: '0' }, [table]);
		var panes = el('div', { class: 'pfv-panes' }, [places, main]);
		var login = el('div', { class: 'pfv-empty', hidden: true });
		host.appendChild(bar); host.appendChild(crumbs); host.appendChild(status); host.appendChild(panes); host.appendChild(login);
		var fileInput = el('input', { type: 'file', multiple: true, hidden: true });
		host.appendChild(fileInput);

		function say(text, isError) { status.textContent = text || ''; status.className = 'pfv-status' + (isError ? ' error' : ''); }
		function failed(e) { say(e && e.message ? e.message : String(e), true); }

		// ------------------------------------------------------------ talking to the server
		function url(action, params) {
			var q = new URLSearchParams();
			Object.keys(params || {}).forEach(function (k) {
				[].concat(params[k]).forEach(function (v) { if (v != null) { q.append(k, v); } });
			});
			var s = q.toString();
			return base + action + (s ? '?' + s : '');
		}
		function read(resp) {
			if (resp.status === 401) { signedOut(); throw new Error('Your session has ended: log in again'); }
			return resp.json().catch(function () { return {}; }).then(function (data) {
				if (!resp.ok) { var err = new Error(data.error || 'The server said ' + resp.status); err.data = data; err.status = resp.status; throw err; }
				return data;
			});
		}
		function get(action, params) { return fetch(url(action, params), { credentials: 'same-origin' }).then(read); }
		function post(action, body) {
			return fetch(base + action, { method: 'POST', credentials: 'same-origin',
				headers: { 'Content-Type': 'application/json', 'X-Files-Web': '1', 'X-Files-Csrf': csrf || '' },
				body: JSON.stringify(body || {}) }).then(read);
		}
		function signedOut() {
			panes.hidden = true; bar.hidden = true; crumbs.hidden = true;
			login.hidden = false;
			login.textContent = 'You are not logged in. ';
			if (options.loginUrl) { login.appendChild(el('a', { href: options.loginUrl, text: 'Log in' })); }
			if (options.onUnauthorized) { options.onUnauthorized(); }
		}

		// ------------------------------------------------------------ formatting
		function size(n) {
			if (n < 1024) { return n + ' B'; }
			var u = ['KB', 'MB', 'GB', 'TB'], i = -1;
			do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
			return (n < 10 ? n.toFixed(1) : Math.round(n)) + ' ' + u[i];
		}
		function when(ms) { return ms ? new Date(ms).toLocaleString() : ''; }
		function icon(e) { return e.link ? '\u{1F517}' : e.kind === 'folder' ? '\u{1F4C1}' : e.kind === 'archive' ? '\u{1F4E6}' : '\u{1F4C4}'; }
		function join(dir, name) { return dir === '/' ? '/' + name : dir + '/' + name; }
		function parent(p) { var i = p.lastIndexOf('/'); return i <= 0 ? '/' : p.substring(0, i); }
		function leaf(p) { return p.substring(p.lastIndexOf('/') + 1); }
		function vol(id) { return session.volumes.filter(function (v) { return v.id === id; })[0]; }
		function current() { return vol(volume); }
		function writable() { var v = current(); return v && !v.readOnly; }

		// ------------------------------------------------------------ the toolbar
		var buttons = {};
		function tool(key, text, title, fn) {
			buttons[key] = button(text, fn, { title: title });
			bar.appendChild(buttons[key]);
		}
		function sep() { bar.appendChild(el('span', { class: 'sep' })); }
		var menus = {};
		function menu(key, text, build) {
			var list = el('ul', { role: 'menu', hidden: true });
			var btn = button(text + ' ▾', function (ev) {
				ev.stopPropagation();
				var open = list.hidden;
				closeMenus();
				if (open) { list.innerHTML = ''; build(list); list.hidden = false; }
			}, { 'aria-haspopup': 'menu' });
			var wrap = el('span', { class: 'pfv-menu' }, [btn, list]);
			menus[key] = { wrap: wrap, list: list, btn: btn };
			bar.appendChild(wrap);
		}
		function item(list, text, fn, disabled) {
			list.appendChild(el('li', { role: 'none' }, [el('button', { type: 'button', role: 'menuitem', text: text, disabled: !!disabled,
				onclick: function () { closeMenus(); fn(); } })]));
		}
		function closeMenus() {
			Object.keys(menus).forEach(function (k) { menus[k].list.hidden = true; });
			var c = document.querySelector('.pfv-context'); if (c) { c.remove(); }
		}
		document.addEventListener('click', closeMenus);

		tool('places', '☰', 'Show the file systems and folders', function () { panes.classList.toggle('show-places'); });
		buttons.places.classList.add('narrow');
		tool('up', '↑ Up', 'Go to the folder above', function () { if (path !== '/') { open(volume, parent(path)); } });
		tool('refresh', 'Refresh', 'Read the folder again', function () { open(volume, path); });
		sep();
		tool('newFolder', 'New folder', 'Make a folder here', function () { askName('New folder', 'Folder name', '', function (n) { return post('mkdir', { v: volume, path: path, name: n }); }); });
		tool('newFile', 'New file', 'Make an empty file here', function () { askName('New file', 'File name', '', function (n) { return post('newfile', { v: volume, path: path, name: n }); }); });
		tool('upload', 'Upload', 'Put files from this computer in this folder', function () { fileInput.value = ''; fileInput.click(); });
		sep();
		tool('download', 'Download', 'Download the selected files (a folder as a zip)', downloadSelected);
		tool('cut', 'Cut', 'Cut the selected files (paste moves them)', function () { copyToClipboard(true); });
		tool('copy', 'Copy', 'Copy the selected files', function () { copyToClipboard(false); });
		tool('paste', 'Paste', 'Paste the cut or copied files here', paste);
		tool('rename', 'Rename', 'Rename the selected file', renameSelected);
		tool('delete', 'Delete', 'Delete the selected files', deleteSelected);
		// a host that wants the user to choose a file (options.pick) gets a Choose button: it is told the name of the
		// file system and the path of the one file that is selected; nothing else of the viewer changes
		if (typeof options.pick === 'function') {
			sep();
			tool('choose', 'Choose', 'Use the selected file', function () {
				var e = selectedEntries()[0], v = current();
				if (e && v) { options.pick(v.name, e.path || join(path, e.name)); }
			});
			buttons.choose.classList.add('primary');
		}
		sep();
		tool('search', 'Search', 'Search this folder and below', searchDialog);
		menu('go', 'Go', function (list) { buildGo(list); });
		var spacer = el('span', { class: 'grow' });
		bar.appendChild(spacer);
		bar.appendChild(el('span', { class: 'pfv-who' }));

		function buildGo(list) {
			item(list, 'Home (top of ' + (current() ? current().name : '') + ')', function () { open(volume, '/'); });
			item(list, showHidden ? 'Hide hidden files' : 'Show hidden files', function () {
				showHidden = !showHidden;
				try { window.localStorage.setItem('parley.files.hidden', showHidden ? 'show' : 'hide'); } catch (e) { /* kept for this visit only */ }
				if (volume) { open(volume, path); }
			});
			if (session.hasFavorites) {
				list.appendChild(el('li', { role: 'none' }, [el('hr')]));
				item(list, 'Add this folder to Favorites…', addFavorite);
				if (!favorites.length) { item(list, '(no favorites yet)', function () {}, true); }
				favorites.forEach(function (f) {
					var label = f.name + ' — ' + (f.root ? f.root + ' ' + f.path : f.scheme + ' ' + f.host);
					list.appendChild(el('li', { role: 'none' }, [el('button', { type: 'button', role: 'menuitem', text: label, title: label,
						onclick: function () { closeMenus(); goFavorite(f); } })]));
				});
				if (favorites.length) {
					list.appendChild(el('li', { role: 'none' }, [el('hr')]));
					item(list, 'Remove a favorite…', removeFavoriteDialog);
				}
			}
			if (session.canConnect) {
				list.appendChild(el('li', { role: 'none' }, [el('hr')]));
				item(list, 'Connect to a server…', function () { connectDialog(null); });
				var here = current();
				if (here && here.remote) {
					item(list, 'Disconnect from ' + here.name, function () { disconnect(here); });
				}
			}
		}

		// ------------------------------------------------------------ dialogs
		function dialog(title, body, buttonsBar) {
			var d = el('dialog', { class: 'pfv-dialog' });
			var form = el('form', { method: 'dialog' }, [el('h2', { text: title })].concat(body));
			form.appendChild(typeof buttonsBar === 'function' ? buttonsBar(d) : buttonsBar);
			d.appendChild(form);
			document.body.appendChild(d);
			d.addEventListener('close', function () { d.remove(); });
			d.addEventListener('cancel', function () { d.remove(); });
			form.addEventListener('submit', function (ev) { ev.preventDefault(); });
			d.showModal();
			return d;
		}
		function bar2(parts) { return el('div', { class: 'bar' }, parts); }
		function closeBtn(d, text) { return button(text || 'Close', function () { d.close(); }); }

		/** a dialog with one text field; run(value) returns a promise: the dialog closes when it is done, or shows what went wrong */
		function askName(title, label, value, run) {
			var input = el('input', { autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', value: value, 'aria-label': label });
			var msg = el('span', { class: 'grow error', role: 'alert' });
			var ok = button('OK', function () {
				var v = input.value.trim();
				if (!v) { msg.textContent = 'A name is needed'; return; }
				msg.textContent = '';
				run(v).then(function () { d.close(); open(volume, path); }, function (e) { msg.textContent = e.message; });
			});
			var d = dialog(title, [el('label', {}, [label, input])], function (dlg) { return bar2([msg, ok, closeBtn(dlg, 'Cancel')]); });
			input.addEventListener('keydown', function (ev) { if (ev.key === 'Enter') { ev.preventDefault(); ok.click(); } });
			input.focus();
			var dot = value.lastIndexOf('.');
			input.setSelectionRange(0, dot > 0 ? dot : value.length);
			return d;
		}

		function confirmDialog(title, text, action, run) {
			var msg = el('span', { class: 'grow error', role: 'alert' });
			var go = button(action, function () {
				run().then(function () { d.close(); }, function (e) { msg.textContent = e.message; });
			});
			var d = dialog(title, [el('p', { text: text })], bar2([msg, go, button('Cancel', function () { d.close(); })]));
			go.focus();
			return d;
		}

		// ------------------------------------------------------------ the session and the places
		function start() {
			get('session').then(function (s) {
				session = s; csrf = s.csrf;
				login.hidden = true; panes.hidden = false; bar.hidden = false; crumbs.hidden = false;
				$('.pfv-who').textContent = s.user;
				return (s.hasFavorites ? get('favorites').then(function (f) { favorites = f.favorites; }, function () { favorites = []; }) : Promise.resolve())
					.then(function () {
						drawPlaces();
						if (s.volumes.length) { open(s.volumes[0].id, '/'); } else { say('There is nothing to show: no file system is given to you here.', true); }
					});
			}).catch(function (e) { if (!login.hidden) { return; } failed(e); });
		}

		function drawPlaces() {
			places.innerHTML = '';
			places.appendChild(el('h3', { text: 'File systems' }));
			var ul = el('ul');
			session.volumes.forEach(function (v) {
				var li = el('li');
				var row = el('div', { class: v.id === volume && path === '/' && !searching ? 'current' : '', title: v.name + (v.readOnly ? ' (read only)' : '') }, [
					el('span', { class: 'twist', text: '▸' }),
					el('span', { class: 'label', text: (v.remote ? '\u{1F310} ' : '\u{1F4BD} ') + v.name + (v.readOnly ? ' (read only)' : '') })]);
				row.addEventListener('click', function () { open(v.id, '/'); });
				if (v.remote) {
					row.appendChild(el('span', { class: 'x', text: '✕', title: 'Disconnect from ' + v.name, onclick: function (ev) { ev.stopPropagation(); disconnect(v); } }));
				}
				li.appendChild(row);
				ul.appendChild(li);
				if (v.id === volume) { li.appendChild(treeNode(v.id, '/', true)); }
			});
			places.appendChild(ul);
		}

		/** the folders below a path: loaded when first opened */
		function treeNode(v, p, expanded) {
			var ul = el('ul');
			var key = v + ' ' + p;
			function fill(names) {
				ul.innerHTML = '';
				names.forEach(function (n) {
					var child = join(p, n);
					var li = el('li');
					var open_ = path === child || path.indexOf(child + '/') === 0;
					var twist = el('span', { class: 'twist', text: open_ ? '▾' : '▸' });
					var row = el('div', { class: path === child && v === volume ? 'current' : '' }, [twist, el('span', { class: 'label', text: '\u{1F4C1} ' + n })]);
					var sub = null;
					twist.addEventListener('click', function (ev) {
						ev.stopPropagation();
						if (sub) { sub.remove(); sub = null; twist.textContent = '▸'; }
						else { sub = treeNode(v, child, true); li.appendChild(sub); twist.textContent = '▾'; }
					});
					row.addEventListener('click', function () { open(v, child); });
					li.appendChild(row);
					if (open_) { sub = treeNode(v, child, true); li.appendChild(sub); }
					ul.appendChild(li);
				});
			}
			if (treeCache[key]) { fill(treeCache[key]); }
			else if (expanded) {
				get('list', { v: v, path: p }).then(function (r) {
					treeCache[key] = r.entries.filter(function (e) { return e.kind === 'folder' && !e.link && (showHidden || !e.hidden); }).map(function (e) { return e.name; });
					fill(treeCache[key]);
				}, function () { /* a folder that can't be read has no subfolders to show */ });
			}
			return ul;
		}

		// ------------------------------------------------------------ the folder
		function open(v, p) {
			say('');
			return get('list', { v: v, path: p }).then(function (r) {
				volume = r.v; path = r.path; entries = r.entries; searching = false; selected = {}; anchor = null;
				treeCache = {}; panes.classList.remove('show-places');
				drawPlaces();
				render();
			}).catch(failed);
		}

		function visible() {
			var list = entries.filter(function (e) { return showHidden || !e.hidden || searching; });
			var dir = sortDir;
			list.sort(function (a, b) {
				var fa = a.kind === 'folder', fb = b.kind === 'folder';
				if (!searching && fa !== fb) { return fa ? -1 : 1; }
				var x, y;
				switch (sortKey) {
					case 'size': x = a.size; y = b.size; break;
					case 'modified': x = a.modified; y = b.modified; break;
					case 'kind': x = a.kind; y = b.kind; break;
					default: x = (a.path || a.name).toLowerCase(); y = (b.path || b.name).toLowerCase();
				}
				return x < y ? -dir : x > y ? dir : 0;
			});
			return list;
		}

		function render() {
			// path bar
			crumbs.innerHTML = '';
			var v = current();
			crumbs.appendChild(el('button', { type: 'button', text: v ? v.name : '', onclick: function () { open(volume, '/'); } }));
			var acc = '';
			path.split('/').filter(Boolean).forEach(function (n) {
				acc += '/' + n; var target = acc;
				crumbs.appendChild(el('span', { class: 'slash', text: '/' }));
				crumbs.appendChild(el('button', { type: 'button', text: n, onclick: function () { open(volume, target); } }));
			});
			if (searching) { crumbs.appendChild(el('span', { class: 'slash', text: '— search results' })); }
			// table
			table.innerHTML = '';
			var head = el('tr');
			[['name', 'Name', ''], ['modified', 'Modified', 'optional'], ['kind', 'Kind', 'optional'], ['size', 'Size', 'num']].forEach(function (c) {
				head.appendChild(el('th', { class: c[2], text: c[1] + (sortKey === c[0] ? (sortDir > 0 ? ' ▴' : ' ▾') : ''),
					onclick: function () { if (sortKey === c[0]) { sortDir = -sortDir; } else { sortKey = c[0]; sortDir = 1; } render(); } }));
			});
			table.appendChild(el('thead', {}, [head]));
			var body = el('tbody');
			var list = visible();
			list.forEach(function (e) {
				var key = e.path || e.name;
				var tr = el('tr', { class: (selected[key] ? 'selected ' : '') + (e.hidden ? 'hidden-file' : ''), draggable: !searching && writable() ? 'true' : null, 'data-key': key }, [
					el('td', { class: 'name' }, [el('span', { class: 'icon', text: icon(e) }), searching ? e.path : e.name]),
					el('td', { class: 'optional', text: when(e.modified) }),
					el('td', { class: 'optional', text: e.link ? 'Link' : e.kind === 'folder' ? 'Folder' : e.kind === 'archive' ? 'Archive' : 'File' }),
					el('td', { class: 'num', text: e.kind === 'folder' ? '' : size(e.size) })]);
				tr.addEventListener('click', function (ev) { selectRow(ev, e, list); });
				tr.addEventListener('dblclick', function () { activate(e); });
				tr.addEventListener('contextmenu', function (ev) {
					ev.preventDefault();
					if (!selected[key]) { selected = {}; selected[key] = true; anchor = key; markSelected(); }
					contextMenu(ev, e);
				});
				if (!searching && writable()) { dragging(tr, e); }
				body.appendChild(tr);
			});
			table.appendChild(body);
			var old = main.querySelector('.pfv-empty'); if (old) { old.remove(); }
			if (!list.length) { main.appendChild(el('div', { class: 'pfv-empty', text: searching ? 'Nothing found.' : 'This folder is empty.' })); }
			updateButtons();
		}

		function selectedEntries() {
			return entries.filter(function (e) { return selected[e.path || e.name]; });
		}
		function markSelected() {
			[].forEach.call(table.querySelectorAll('tbody tr'), function (tr) { tr.classList.toggle('selected', !!selected[tr.getAttribute('data-key')]); });
			updateButtons();
		}
		function selectRow(ev, e, list) {
			var key = e.path || e.name;
			if (ev.shiftKey && anchor) {
				var keys = list.map(function (x) { return x.path || x.name; });
				var a = keys.indexOf(anchor), b = keys.indexOf(key);
				selected = {};
				keys.slice(Math.min(a, b), Math.max(a, b) + 1).forEach(function (k) { selected[k] = true; });
			} else if (ev.ctrlKey || ev.metaKey) {
				if (selected[key]) { delete selected[key]; } else { selected[key] = true; }
				anchor = key;
			} else { selected = {}; selected[key] = true; anchor = key; }
			markSelected();
		}
		function updateButtons() {
			var n = selectedEntries().length, w = writable(), v = current();
			buttons.up.disabled = path === '/' || searching;
			buttons.newFolder.disabled = buttons.newFile.disabled = buttons.upload.disabled = !w || searching;
			buttons.download.disabled = n === 0;
			buttons.cut.disabled = !w || n === 0 || searching;
			buttons.copy.disabled = n === 0 || searching;
			buttons.paste.disabled = !w || !clipboard || searching;
			buttons.rename.disabled = !w || n !== 1 || searching;
			buttons.delete.disabled = !w || n === 0 || searching;
			buttons.search.disabled = !v;
			if (buttons.choose) {
				var one = selectedEntries();
				buttons.choose.disabled = !v || one.length !== 1 || one[0].kind === 'folder';
			}
		}

		/** where a name is: in a search, its own path's folder; else the folder shown */
		function dirOf(e) { return e.path ? parent(e.path) : path; }
		function nameOf(e) { return e.path ? leaf(e.path) : e.name; }

		function activate(e) {
			var target = e.path || join(path, e.name);
			if (e.kind === 'folder') { open(volume, target); }
			else if (/\.(png|jpe?g|gif|webp|bmp)$/i.test(e.name || e.path)) { showImage(e, target); }
			else if (/\.pdf$/i.test(e.name || e.path)) { window.open(url('view', { v: volume, path: target }), '_blank', 'noopener'); }
			else if (e.kind === 'archive') { expandArchive(e); }
			else { editText(e, target); }
		}

		// ------------------------------------------------------------ the context menu
		function contextMenu(ev, e) {
			closeMenus();
			var sel = selectedEntries(), one = sel.length === 1, w = writable() && !searching;
			var menuEl = el('div', { class: 'pfv-context', role: 'menu' });
			function add(text, fn, disabled) {
				menuEl.appendChild(el('button', { type: 'button', role: 'menuitem', text: text, disabled: !!disabled, onclick: function () { closeMenus(); fn(); } }));
			}
			add(e.kind === 'folder' ? 'Open' : 'Open / edit', function () { activate(e); }, !one);
			if (searching && one) { add('Show in its folder', function () { open(volume, parent(e.path)); }); }
			add('Download', downloadSelected);
			menuEl.appendChild(el('hr'));
			add('Cut', function () { copyToClipboard(true); }, !w);
			add('Copy', function () { copyToClipboard(false); }, searching);
			add('Paste here', paste, !w || !clipboard);
			add('Rename…', renameSelected, !w || !one);
			add('Delete…', deleteSelected, !w);
			menuEl.appendChild(el('hr'));
			add('Compress to zip', compressSelected, !w);
			add('Expand', function () { expandArchive(sel[0]); }, !w || !one || sel[0].kind !== 'archive');
			add('Properties…', function () { properties(sel[0]); }, !one);
			document.body.appendChild(menuEl);
			var x = Math.min(ev.clientX, window.innerWidth - menuEl.offsetWidth - 4), y = Math.min(ev.clientY, window.innerHeight - menuEl.offsetHeight - 4);
			menuEl.style.left = Math.max(0, x) + 'px'; menuEl.style.top = Math.max(0, y) + 'px';
		}

		// ------------------------------------------------------------ download, clipboard, delete, rename
		function downloadOne(target) {
			var a = document.createElement('a');
			a.href = url('download', { v: volume, path: target }); a.rel = 'noopener';
			document.body.appendChild(a); a.click(); a.remove();
		}

		function downloadSelected() {
			var sel = selectedEntries();
			if (!sel.length) { return; }
			var a = document.createElement('a');
			if (sel.length === 1 && sel[0].kind !== 'folder') {
				a.href = url('download', { v: volume, path: sel[0].path || join(path, sel[0].name) });
			} else if (!searching) {
				a.href = url('zip', { v: volume, path: path, n: sel.map(function (e) { return e.name; }) });
			} else { say('Download one file of the search results at a time', true); return; }
			a.rel = 'noopener'; document.body.appendChild(a); a.click(); a.remove();
		}

		function copyToClipboard(cut) {
			var sel = selectedEntries();
			if (!sel.length || searching) { return; }
			clipboard = { v: volume, path: path, names: sel.map(function (e) { return e.name; }), cut: cut };
			say((cut ? 'Cut ' : 'Copied ') + sel.length + (sel.length === 1 ? ' item' : ' items'));
			updateButtons();
		}

		function paste() { if (clipboard) { transfer(clipboard, volume, path, 'fail'); } }

		function transfer(src, toV, toPath, conflict) {
			say((src.cut ? 'Moving' : 'Copying') + '…');
			return post(src.cut ? 'move' : 'copy', { v: src.v, path: src.path, names: src.names, toV: toV, toPath: toPath, conflict: conflict }).then(function (r) {
				if (src.cut && clipboard === src) { clipboard = null; }
				say((src.cut ? 'Moved ' : 'Copied ') + r.done + (r.done === 1 ? ' item' : ' items') + (r.skipped ? ', ' + r.skipped + ' left alone' : ''));
				return open(volume, path);
			}, function (e) {
				if (e.status === 409 && e.data && e.data.conflicts) { clash(src, toV, toPath, e.data.conflicts); }
				else { failed(e); }
			});
		}

		function clash(src, toV, toPath, names) {
			var msg = names.length === 1 ? names[0] + ' is already in that folder.' : names.length + ' of them are already in that folder (' + names.slice(0, 3).join(', ') + (names.length > 3 ? ' …' : '') + ').';
			dialog('Already there', [el('p', { text: msg })], function (d) { return bar2([
				button('Replace', function () { d.close(); transfer(src, toV, toPath, 'replace'); }),
				button('Keep both', function () { d.close(); transfer(src, toV, toPath, 'rename'); }),
				button('Skip these', function () { d.close(); transfer(src, toV, toPath, 'skip'); }),
				closeBtn(d, 'Cancel')]); });
		}

		function renameSelected() {
			var sel = selectedEntries();
			if (sel.length !== 1) { return; }
			var e = sel[0];
			askName('Rename', 'New name', e.name, function (n) { return post('rename', { v: volume, path: path, from: e.name, to: n }); });
		}

		function deleteSelected() {
			var sel = selectedEntries();
			if (!sel.length || searching) { return; }
			var text = sel.length === 1 ? 'Delete ' + sel[0].name + (sel[0].kind === 'folder' ? ' and everything in it' : '') + '? This can’t be undone.'
				: 'Delete these ' + sel.length + ' items, with everything in the folders? This can’t be undone.';
			confirmDialog('Delete', text, 'Delete', function () {
				return post('delete', { v: volume, path: path, names: sel.map(function (e) { return e.name; }) }).then(function (r) {
					say('Deleted ' + r.deleted + (r.deleted === 1 ? ' item' : ' items')); return open(volume, path);
				});
			});
		}

		function compressSelected() {
			var sel = selectedEntries();
			if (!sel.length || searching) { return; }
			say('Compressing…');
			post('compress', { v: volume, path: path, names: sel.map(function (e) { return e.name; }) }).then(function (r) {
				say('Made ' + r.name); return open(volume, path);
			}, failed);
		}

		function expandArchive(e) {
			if (!e || e.kind !== 'archive') { return; }
			if (!writable()) { say('This file system is read only', true); return; }
			say('Expanding…');
			post('expand', { v: volume, path: dirOf(e), name: nameOf(e) }).then(function (r) {
				say('Expanded into ' + r.name); return open(volume, path);
			}, failed);
		}

		// ------------------------------------------------------------ upload and drag and drop
		function uploadFiles(files, toPath, overwrite) {
			files = [].slice.call(files);
			if (!files.length) { return; }
			var max = session.maxUploadMb ? session.maxUploadMb * 1024 * 1024 : 0;
			var i = 0, done = 0, conflicts = [];
			function next() {
				if (i >= files.length) {
					say('Uploaded ' + done + (done === 1 ? ' file' : ' files'));
					if (conflicts.length) { uploadClash(conflicts, toPath); }
					return open(volume, path);
				}
				var f = files[i++];
				if (max && f.size > max) { say(f.name + ' is bigger than the ' + session.maxUploadMb + ' MB a file may be', true); return next(); }
				say('Uploading ' + f.name + ' (' + i + ' of ' + files.length + ')…');
				return fetch(url('upload', { v: volume, path: toPath, name: f.name, overwrite: overwrite ? '1' : null }), { method: 'PUT', credentials: 'same-origin',
					headers: { 'X-Files-Web': '1', 'X-Files-Csrf': csrf || '', 'Content-Type': 'application/octet-stream' }, body: f })
					.then(read).then(function () { done++; }, function (e) { if (e.status === 409) { conflicts.push(f); } else { failed(e); throw e; } })
					.then(next);
			}
			return next().catch(function () { /* said already */ });
		}
		function uploadClash(files, toPath) {
			var d = dialog('Already there', [el('p', { text: files.length === 1 ? files[0].name + ' is already in this folder.' : files.length + ' of the files are already in this folder.' })],
				bar2([button('Replace', function () { d.close(); uploadFiles(files, toPath, true); }), button('Skip', function () { d.close(); })]));
		}
		fileInput.addEventListener('change', function () { uploadFiles(fileInput.files, path, false); });
		main.addEventListener('dragover', function (ev) {
			if (ev.dataTransfer && [].indexOf.call(ev.dataTransfer.types, 'Files') >= 0 && writable() && !searching) { ev.preventDefault(); main.classList.add('drop'); }
		});
		main.addEventListener('dragleave', function () { main.classList.remove('drop'); });
		main.addEventListener('drop', function (ev) {
			main.classList.remove('drop');
			if (ev.dataTransfer && ev.dataTransfer.files.length && writable() && !searching) { ev.preventDefault(); uploadFiles(ev.dataTransfer.files, path, false); }
		});

		/** drag a row onto a folder row to move it (hold Ctrl or Alt to copy) */
		function dragging(tr, e) {
			tr.addEventListener('dragstart', function (ev) {
				if (!selected[e.name]) { selected = {}; selected[e.name] = true; markSelected(); }
				ev.dataTransfer.setData('text/x-parley-files', JSON.stringify(selectedEntries().map(function (x) { return x.name; })));
				ev.dataTransfer.effectAllowed = 'copyMove';
			});
			if (e.kind === 'folder') {
				tr.addEventListener('dragover', function (ev) {
					if ([].indexOf.call(ev.dataTransfer.types, 'text/x-parley-files') >= 0 || [].indexOf.call(ev.dataTransfer.types, 'Files') >= 0) { ev.preventDefault(); ev.stopPropagation(); tr.classList.add('dragover'); }
				});
				tr.addEventListener('dragleave', function () { tr.classList.remove('dragover'); });
				tr.addEventListener('drop', function (ev) {
					tr.classList.remove('dragover');
					var target = join(path, e.name);
					if (ev.dataTransfer.files && ev.dataTransfer.files.length) { ev.preventDefault(); ev.stopPropagation(); uploadFiles(ev.dataTransfer.files, target, false); return; }
					var raw = ev.dataTransfer.getData('text/x-parley-files');
					if (!raw) { return; }
					ev.preventDefault(); ev.stopPropagation();
					var names = JSON.parse(raw).filter(function (n) { return n !== e.name; });
					if (names.length) { transfer({ v: volume, path: path, names: names, cut: !(ev.ctrlKey || ev.altKey) }, volume, target, 'fail'); }
				});
			}
		}

		// ------------------------------------------------------------ view, edit, properties
		function showImage(e, target) {
			dialog(e.name || leaf(target), [el('img', { class: 'preview', alt: e.name || '', src: url('view', { v: volume, path: target }) })],
				function (d) { return bar2([el('span', { class: 'grow' }), button('Download', function () { downloadOne(target); }), closeBtn(d)]); });
		}

		function editText(e, target) {
			get('text', { v: volume, path: target }).then(function (t) {
				var area = el('textarea', { rows: '22', spellcheck: 'false', 'aria-label': 'Text of ' + (e.name || leaf(target)) });
				area.value = t.text;
				var modified = t.modified, ro = t.readOnly;
				var msg = el('span', { class: 'grow', role: 'status' });
				var save = button('Save', function () { doSave(false); });
				function doSave(force) {
					msg.textContent = ''; msg.className = 'grow';
					post('save', { v: volume, path: target, text: area.value, modified: modified, force: force }).then(function (r) {
						modified = r.modified; msg.textContent = 'Saved'; open(volume, path).then(function () { /* the list shows the new time */ });
					}, function (err) {
						if (err.status === 409 && err.data && err.data.changed) {
							msg.className = 'grow error'; msg.textContent = 'Changed by someone else since you opened it. ';
							msg.appendChild(el('button', { type: 'button', class: 'link', text: 'Save over it', onclick: function () { doSave(true); } }));
						} else { msg.className = 'grow error'; msg.textContent = err.message; }
					});
				}
				if (ro) { save.disabled = true; msg.textContent = 'Read only'; }
				var d = dialog(e.name || leaf(target), [area], bar2([msg, save, button('Download', function () { downloadOne(target); }), button('Close', function () { d.close(); })]));
				area.focus();
			}, function (err) {
				if (err.status === 415) {
					// not text, or too big to edit here: offer to download it
					var d = dialog(e.name || leaf(target), [el('p', { text: err.message + '.' }), el('p', { text: 'Do you want to download it?' })],
						bar2([el('span', { class: 'grow' }), button('Download', function () { d.close(); downloadOne(target); }), button('Cancel', function () { d.close(); })]));
				} else { failed(err); }
			});
		}

		function properties(e) {
			var target = e.path || join(path, e.name);
			get('properties', { v: volume, path: target }).then(function (p) {
				var dl = el('dl');
				function row(k, v) { if (v !== undefined && v !== null && v !== '') { dl.appendChild(el('dt', { text: k })); dl.appendChild(el('dd', { text: String(v) })); } }
				row('Name', p.name); row('Where', p.path); row('Kind', p.kind === 'folder' ? 'Folder' : 'File');
				row(p.kind === 'folder' ? 'Items' : 'Size', p.kind === 'folder' ? p.items : size(p.size) + ' (' + p.size.toLocaleString() + ' bytes)');
				row('Modified', when(p.modified)); row('Owner', p.owner); row('Group', p.group);
				row('Link to', p.linkText);
				row('You can', [p.readable ? 'read' : null, p.writable ? 'change' : null, p.executable ? 'run' : null].filter(Boolean).join(', '));
				dialog('Properties', [dl], function (d) { return bar2([el('span', { class: 'grow' }), closeBtn(d)]); });
			}, failed);
		}

		// ------------------------------------------------------------ search
		function searchDialog() {
			var name = el('input', { autocomplete: 'off', placeholder: 'part of a name, or a pattern like *.txt' });
			var content = el('input', { autocomplete: 'off', placeholder: 'text the file holds (optional)' });
			var type = el('select', {}, [el('option', { value: '', text: 'Anything' }), el('option', { value: 'file', text: 'Files' }), el('option', { value: 'folder', text: 'Folders' }), el('option', { value: 'link', text: 'Links' })]);
			var sizeOp = el('select', {}, [el('option', { value: '', text: 'any size' }), el('option', { value: 'greater_than', text: 'bigger than' }), el('option', { value: 'less_than', text: 'smaller than' })]);
			var sizeKb = el('input', { type: 'number', min: '0', value: '0', 'aria-label': 'Size in KB' });
			var dateOp = el('select', {}, [el('option', { value: '', text: 'any time' }), el('option', { value: 'greater_than', text: 'changed after' }), el('option', { value: 'less_than', text: 'changed before' })]);
			var dateVal = el('input', { type: 'date', 'aria-label': 'Date' });
			var cs = el('input', { type: 'checkbox' });
			var msg = el('span', { class: 'grow', role: 'status' });
			var go = button('Search', function () {
				msg.className = 'grow'; msg.textContent = 'Searching…'; go.disabled = true;
				var req = { v: volume, path: path, name: name.value.trim(), content: content.value, type: type.value, caseSensitive: cs.checked,
					sizeOp: sizeOp.value, size1: Math.round((+sizeKb.value || 0) * 1024), dateOp: dateOp.value, date1: dateVal.value ? new Date(dateVal.value + 'T00:00:00').getTime() : 0 };
				post('search', req).then(function (r) {
					d.close();
					entries = r.hits.map(function (h) { return { name: h.name, path: h.path, kind: h.kind, link: h.link, size: h.size, modified: h.modified, hidden: false }; });
					searching = true; selected = {}; render();
					say(r.hits.length + (r.hits.length === 1 ? ' match' : ' matches') + (r.truncated ? ' (the first ones: narrow the search)' : '') + (r.timedOut ? ' (the search ran out of time)' : ''), r.truncated || r.timedOut);
				}, function (e) { go.disabled = false; msg.className = 'grow error'; msg.textContent = e.message; });
			});
			var d = dialog('Search ' + (path === '/' ? current().name : path), [
				el('label', {}, ['Name', name]), el('label', {}, ['Contains', content]), el('label', {}, ['Kind', type]),
				el('div', { class: 'row' }, [el('label', {}, ['Size', sizeOp]), el('label', {}, ['KB', sizeKb])]),
				el('div', { class: 'row' }, [el('label', {}, ['Date', dateOp]), el('label', {}, ['', dateVal])]),
				el('label', { class: 'inline' }, [cs, 'Match capitals exactly'])], bar2([msg, go, button('Close', function () { d.close(); })]));
			name.focus();
			d.addEventListener('keydown', function (ev) { if (ev.key === 'Enter' && ev.target.tagName !== 'SELECT' && ev.target.tagName !== 'TEXTAREA') { ev.preventDefault(); go.click(); } });
		}

		// ------------------------------------------------------------ favorites and connections
		function addFavorite() {
			var v = current();
			askName('Add to Favorites', 'Name', path === '/' ? v.name : leaf(path), function (n) {
				var body = { name: n, v: volume, path: path };
				if (v.remote && lastConnection[volume]) { Object.assign(body, lastConnection[volume]); }
				return post('favorites/add', body).then(function () { return get('favorites').then(function (f) { favorites = f.favorites; }); });
			});
		}
		function removeFavoriteDialog() {
			var sel = el('select', {}, favorites.map(function (f) { return el('option', { value: f.name, text: f.name }); }));
			var msg = el('span', { class: 'grow error', role: 'alert' });
			var d = dialog('Remove a favorite', [el('label', {}, ['Favorite', sel])], bar2([msg, button('Remove', function () {
				post('favorites/remove', { name: sel.value }).then(function () { return get('favorites'); }).then(function (f) { favorites = f.favorites; d.close(); }, function (e) { msg.textContent = e.message; });
			}), button('Close', function () { d.close(); })]));
		}
		function goFavorite(f) {
			if (f.root) {
				var v = session.volumes.filter(function (x) { return x.name === f.root && !x.remote; })[0];
				if (!v) { say('That favorite’s file system is not yours here any more', true); return; }
				open(v.id, f.path);
			} else { connectDialog(f); }
		}

		var lastConnection = {};      // volume id -> what to save in a favorite (no secret)
		function connectDialog(f) {
			var scheme = el('select', {}, session.schemes.map(function (s) { return el('option', { value: s, text: s }); }));
			var hostIn = el('input', { autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', 'aria-label': 'Server' });
			var port = el('input', { type: 'number', min: '0', max: '65535', placeholder: 'default', 'aria-label': 'Port' });
			var user = el('input', { autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', 'aria-label': 'User' });
			var pass = el('input', { type: 'password', autocomplete: 'off', 'aria-label': 'Password' });
			// logging in with a private key (sftp): the key's text, from a file on this computer or pasted, or a file in the user's own files
			var auth = el('select', { 'aria-label': 'Log in with' }, [el('option', { value: 'password', text: 'Password' }), el('option', { value: 'key', text: 'A key file from this computer' }),
				el('option', { value: 'keyfile', text: 'A key file in my files' })]);
			var keyText = el('textarea', { rows: '4', spellcheck: 'false', autocomplete: 'off', placeholder: '-----BEGIN OPENSSH PRIVATE KEY-----', 'aria-label': 'Private key' });
			var keyPick = el('input', { type: 'file', 'aria-label': 'Choose the key file' });
			keyPick.addEventListener('change', function () {
				var file = keyPick.files[0];
				if (!file) { return; }
				if (file.size > 65536) { msg.className = 'grow error'; msg.textContent = file.name + ' is too big to be a private key'; keyPick.value = ''; return; }
				file.text().then(function (t) { keyText.value = t; msg.textContent = ''; });
			});
			var keyPath = el('input', { autocomplete: 'off', autocapitalize: 'none', spellcheck: 'false', placeholder: '/.ssh/id_ed25519', 'aria-label': 'Key file in my files', list: 'pfv-key-paths' });
			var keySuggestions = el('datalist', { id: 'pfv-key-paths' });
			keyPath.addEventListener('input', function () { suggestPaths(keyPath.value, keySuggestions); });
			var keyChoose = button('Choose…', function () { chooseFile('Choose the key file', keyPath.value, function (p) { keyPath.value = p; }); });
			var passRow = el('label', {}, ['Password', pass]);
			var authRow = el('label', {}, ['Log in with', auth]);
			var keyRow = el('label', {}, ['Private key (kept in memory for this connection only)', keyText, keyPick]);
			var keyPathRow = el('label', {}, ['Key file in my files', el('div', { class: 'row' }, [keyPath, keyChoose, keySuggestions])]);
			function showAuth() {
				var keys = session.keySchemes && session.keySchemes.indexOf(scheme.value) >= 0;
				authRow.hidden = !keys;
				if (!keys) { auth.value = 'password'; }
				passRow.hidden = auth.value !== 'password'; keyRow.hidden = auth.value !== 'key'; keyPathRow.hidden = auth.value !== 'keyfile';
			}
			scheme.addEventListener('change', showAuth); auth.addEventListener('change', showAuth);
			var start = el('input', { autocomplete: 'off', placeholder: '/ (the top)', 'aria-label': 'Folder' });
			if (f) { scheme.value = f.scheme; hostIn.value = f.host; if (f.port) { port.value = f.port; } user.value = f.user || ''; start.value = f.path || ''; }
			var msg = el('span', { class: 'grow', role: 'alert' });
			var go = button('Connect', function () {
				msg.className = 'grow'; msg.textContent = 'Connecting…'; go.disabled = true;
				var body = { scheme: scheme.value, host: hostIn.value.trim(), port: +port.value || 0, user: user.value.trim(), password: auth.value === 'password' ? pass.value : '', path: start.value.trim() || null, name: f ? f.name : '' };
				if (auth.value === 'key') { body.auth = 'key'; body.key = keyText.value; } else if (auth.value === 'keyfile') { body.auth = 'keyfile'; body.keyPath = keyPath.value.trim(); }
				post('connect', body).then(function (r) {
					pass.value = ''; keyText.value = ''; keyPick.value = '';
					// (what a favorite keeps: the way the user logged in, never a password or a key)
					lastConnection[r.id] = { scheme: body.scheme, host: body.host, port: body.port, user: body.user, auth: body.auth || 'password', keyPath: body.keyPath || '' };
					return get('session').then(function (s) { session = s; csrf = s.csrf; d.close(); return open(r.id, '/'); });
				}, function (e) {
					go.disabled = false; msg.className = 'grow error'; msg.textContent = e.message;
					if (e.status === 409 && e.data && e.data.hostKey) {
						// the server's key is not one the host trusts: show its fingerprint and ask
						msg.textContent = '';
						trustKey(body, function () { go.click(); });
					}
				});
			});
			var d = dialog('Connect to a server', [el('label', {}, ['Kind', scheme]), el('div', { class: 'row' }, [el('label', {}, ['Server', hostIn]), el('label', {}, ['Port', port])]),
				el('div', { class: 'row' }, [el('label', {}, ['User', user]), passRow]), authRow, keyRow, keyPathRow, el('label', {}, ['Start in folder', start])],
				bar2([msg, go, button('Cancel', function () { d.close(); })]));
			if (f && (f.auth === 'key' || f.auth === 'keyfile') && session.keySchemes && session.keySchemes.indexOf(scheme.value) >= 0) {
				auth.value = f.auth; keyPath.value = f.auth === 'keyfile' ? (f.keyPath || '') : '';
			}
			showAuth();
			(f && f.host ? (auth.value === 'password' ? pass : go) : hostIn).focus();
			d.addEventListener('keydown', function (ev) { if (ev.key === 'Enter' && ev.target.tagName !== 'SELECT') { ev.preventDefault(); go.click(); } });
		}
		/** the first of the user's own file systems (a connection is not one), or undefined */
		function ownVolume() {
			var found;
			session.volumes.forEach(function (v) { if (!v.remote && !found) { found = v; } });
			return found;
		}
		var folderCache = {};   // for the path suggestions: folder -> its entries (kept while the page is open)
		/** @return a promise of the entries of one of the user's own folders, hidden ones too (the key folder is .ssh) */
		function entriesOf(v, folder) {
			var key = v.id + ' ' + folder;
			if (folderCache[key]) { return Promise.resolve(folderCache[key]); }
			return get('list', { v: v.id, path: folder }).then(function (r) { folderCache[key] = r.entries; return r.entries; });
		}
		function sorted(list) {
			return list.slice().sort(function (a, b) {
				var fa = a.kind === 'folder', fb = b.kind === 'folder';
				if (fa !== fb) { return fa ? -1 : 1; }
				return a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1;
			});
		}
		/** fills a datalist with the paths that continue what is typed (the folder's entries that start with the last part) */
		function suggestPaths(typed, datalist) {
			var v = ownVolume();
			if (!v) { return; }
			var t = typed.charAt(0) === '/' ? typed : '/' + typed;
			var cut = t.lastIndexOf('/');
			var folder = cut <= 0 ? '/' : t.substring(0, cut), start = t.substring(cut + 1).toLowerCase();
			entriesOf(v, folder).then(function (list) {
				datalist.innerHTML = '';
				sorted(list).filter(function (e) { return e.name.toLowerCase().indexOf(start) === 0; }).slice(0, 50).forEach(function (e) {
					datalist.appendChild(el('option', { value: (folder === '/' ? '' : folder) + '/' + e.name + (e.kind === 'folder' ? '/' : '') }));
				});
			}, function () { datalist.innerHTML = ''; /* a folder that is not there has nothing to suggest */ });
		}
		/** a small dialog of the user's own files: folders to go into, a file to choose; done(path) gets the chosen file's path */
		function chooseFile(title, from, done) {
			var v = ownVolume();
			if (!v) { say('You have no files here to choose from', true); return; }
			folderCache = {};   // (what is there now: a key may have been uploaded since)
			var here = from && from.trim() ? parent(from.trim().charAt(0) === '/' ? from.trim() : '/' + from.trim()) : '/';
			var where = el('div', { class: 'grow', style: 'font-weight:600;overflow-wrap:anywhere' });
			var list = el('ul', { class: 'found' });
			var msg = el('span', { class: 'grow error', role: 'alert' });
			var d;
			function show(folder) {
				here = folder;
				where.textContent = v.name + ' ' + folder;
				list.innerHTML = '';
				if (folder !== '/') {
					list.appendChild(el('li', { onclick: function () { show(parent(folder)); } }, [el('span', { text: '⬆ Up' })]));
				}
				entriesOf(v, folder).then(function (entries) {
					msg.textContent = '';
					sorted(entries).forEach(function (e) {
						var isFolder = e.kind === 'folder';
						var full = (folder === '/' ? '' : folder) + '/' + e.name;
						list.appendChild(el('li', { onclick: function () { if (isFolder) { show(full); } else { d.close(); done(full); } } },
							[el('span', { text: (isFolder ? '📁 ' : '📄 ') + e.name })]));
					});
					if (!entries.length) { list.appendChild(el('li', {}, [el('span', { text: '(nothing here)' })])); }
				}, function (err) { msg.textContent = err.message; });
			}
			d = dialog(title, [where, list], bar2([msg, button('Cancel', function () { d.close(); })]));
			show(here);
		}
		/** shows the fingerprint of the key a server offers; Trust adds it to the host's trusted keys, then again() connects */
		function trustKey(body, again) {
			var req = { scheme: body.scheme, host: body.host, port: body.port };
			post('hostkey', req).then(function (k) {
				var where = k.host + (k.port && k.port !== 22 ? ':' + k.port : '');
				var changed = k.state === 'changed', trusted = k.state === 'trusted';
				var text = changed
					? where + ' offers a key that is not the one trusted before: ' + k.type + ' ' + k.fingerprint + '. The server may have been replaced, or someone may be pretending to be it. It is not changed here: ask the server\'s owner.'
					: trusted ? where + ' is trusted already (' + k.type + ' ' + k.fingerprint + ').'
					: where + ' offers the key ' + k.type + ' ' + k.fingerprint + '. Compare it with the server\'s own fingerprint before you trust it.';
				var msg = el('span', { class: 'grow error', role: 'alert' });
				var ok = button(trusted ? 'Connect' : 'Trust', function () {
					ok.disabled = true;
					if (trusted) { dlg.close(); again(); return; }
					post('trust', { scheme: body.scheme, host: body.host, port: body.port, fingerprint: k.fingerprint }).then(function () {
						dlg.close(); again();
					}, function (e) { ok.disabled = false; msg.textContent = e.message; });
				});
				if (changed) { ok.hidden = true; }
				var dlg = dialog('Trust this server?', [el('p', { text: text, class: 'pfv-fingerprint' })], bar2([msg, ok, button(changed ? 'Close' : 'Cancel', function () { dlg.close(); })]));
			}, failed);
		}
		function disconnect(v) {
			post('disconnect', { v: v.id }).then(function () { return get('session'); }).then(function (s) {
				session = s; delete lastConnection[v.id];
				if (volume === v.id) { open(s.volumes[0].id, '/'); } else { drawPlaces(); }
			}, failed);
		}

		// ------------------------------------------------------------ keyboard
		main.addEventListener('keydown', function (ev) {
			var sel = selectedEntries();
			if (ev.key === 'Delete' && sel.length && writable()) { ev.preventDefault(); deleteSelected(); }
			else if (ev.key === 'F2' && sel.length === 1 && writable()) { ev.preventDefault(); renameSelected(); }
			else if (ev.key === 'Enter' && sel.length === 1) { ev.preventDefault(); activate(sel[0]); }
			else if (ev.key === 'Backspace' && path !== '/' && !searching) { ev.preventDefault(); open(volume, parent(path)); }
			else if ((ev.ctrlKey || ev.metaKey) && ev.key.toLowerCase() === 'a') { ev.preventDefault(); selected = {}; visible().forEach(function (e) { selected[e.path || e.name] = true; }); markSelected(); }
			else if ((ev.ctrlKey || ev.metaKey) && ev.key.toLowerCase() === 'c' && sel.length) { ev.preventDefault(); copyToClipboard(false); }
			else if ((ev.ctrlKey || ev.metaKey) && ev.key.toLowerCase() === 'x' && sel.length) { ev.preventDefault(); copyToClipboard(true); }
			else if ((ev.ctrlKey || ev.metaKey) && ev.key.toLowerCase() === 'v' && clipboard) { ev.preventDefault(); paste(); }
		});
		main.addEventListener('click', function (ev) { if (ev.target === main) { selected = {}; markSelected(); } });

		start();
		return { open: function (v, p) { return open(v, p); }, refresh: function () { return open(volume, path); } };
	}

	root.ParleyFilesViewer = { mount: mount };
})(window);
