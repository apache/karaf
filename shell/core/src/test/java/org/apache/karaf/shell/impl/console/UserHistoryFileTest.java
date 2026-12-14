/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.karaf.shell.impl.console;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Test;

public class UserHistoryFileTest {

    private static final Path ROOT = Paths.get("home", ".karaf", "karaf.history");
    private static final Path CHILD = Paths.get("home", ".karaf", "karaf.history.child");

    @Test
    public void eachUserGetsTheirOwnFile() {
        assertEquals(ROOT.resolveSibling("karaf.history.karaf"), ConsoleSessionImpl.userHistoryFile(ROOT, "karaf"));
        assertEquals(ROOT.resolveSibling("karaf.history.alice"), ConsoleSessionImpl.userHistoryFile(ROOT, "alice"));
        assertEquals(CHILD.resolveSibling("karaf.history.child.alice"), ConsoleSessionImpl.userHistoryFile(CHILD, "alice"));
    }

    @Test
    public void sessionWithoutUserKeepsTheFile() {
        assertEquals(ROOT, ConsoleSessionImpl.userHistoryFile(ROOT, null));
        assertEquals(ROOT, ConsoleSessionImpl.userHistoryFile(ROOT, ""));
    }

    @Test
    public void userNameCannotLeaveTheDirectory() {
        Path file = ConsoleSessionImpl.userHistoryFile(ROOT, "../../etc/passwd");
        assertEquals(ROOT.getParent(), file.getParent());
        assertEquals("karaf.history.%2E%2E%2F%2E%2E%2Fetc%2Fpasswd", file.getFileName().toString());
        file = ConsoleSessionImpl.userHistoryFile(ROOT, "..\\x");
        assertEquals(ROOT.getParent(), file.getParent());
        assertEquals("karaf.history.%2E%2E%5Cx", file.getFileName().toString());
    }

    @Test
    public void userNameCannotTakeTheFileOfAChildInstanceUser() {
        // root user "child.alice" and user "alice" of the child instance
        assertNotEquals(ConsoleSessionImpl.userHistoryFile(CHILD, "alice"),
                ConsoleSessionImpl.userHistoryFile(ROOT, "child.alice"));
        assertEquals("karaf.history.child%2Ealice",
                ConsoleSessionImpl.userHistoryFile(ROOT, "child.alice").getFileName().toString());
    }

    @Test
    public void otherCharactersAreEncoded() {
        assertEquals("karaf.history.john_doe-2", ConsoleSessionImpl.userHistoryFile(ROOT, "john_doe-2").getFileName().toString());
        assertEquals("karaf.history.john%20doe%40example%2Ecom",
                ConsoleSessionImpl.userHistoryFile(ROOT, "john doe@example.com").getFileName().toString());
        assertEquals("karaf.history.%C3%A9lodie", ConsoleSessionImpl.userHistoryFile(ROOT, "élodie").getFileName().toString());
        // the escape character itself, so that encoded names can't collide
        assertEquals("karaf.history.%252E", ConsoleSessionImpl.userHistoryFile(ROOT, "%2E").getFileName().toString());
    }
}
