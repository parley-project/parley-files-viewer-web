/* The page of its own (viewer.html): the viewer fills the page. The host's login comes first: with no login the
   viewer says so and links to the host's start page. */
(function () {
	'use strict';
	ParleyFilesViewer.mount(document.getElementById('files'), { api: '../files/api/', loginUrl: '../' });
})();
