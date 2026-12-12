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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;

/** What the viewer keeps in a login session: the connections the user made, closed when the session ends. */
final class ViewerState implements HttpSessionBindingListener {

	static final String ATTRIBUTE = ViewerState.class.getName();

	private final Map<String,Volume> connections = new LinkedHashMap<>();
	private int counter;
	private boolean closed;

	synchronized List<Volume> connections() {
		return new ArrayList<>(connections.values());
	}

	synchronized Volume connection(String id) {
		return connections.get(id);
	}

	synchronized int count() {
		return connections.size();
	}

	/** @return the volume made, or null if the session has ended (the connection is then closed) */
	synchronized Volume add(String name, FileConnection connection) {
		if( closed ) {
			connection.close();
			return null;
		}
		String id = "c"+(++counter);
		Volume ret = new Volume(id, name, connection.getRoot(), false, connection);
		connections.put(id, ret);
		return ret;
	}

	synchronized boolean remove(String id) {
		Volume v = connections.remove(id);
		if( v != null ) {
			v.connection.close();
		}
		return v != null;
	}

	@Override
	public void valueUnbound(HttpSessionBindingEvent event) {
		synchronized (this) {
			closed = true;
			for(Volume v : connections.values()) {
				v.connection.close();
			}
			connections.clear();
		}
	}
}
