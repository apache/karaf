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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;

import org.apache.felix.service.threadio.ThreadIO;
import org.apache.karaf.shell.api.console.Session;
import org.easymock.EasyMock;
import org.jline.terminal.impl.ExternalTerminal;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ConsoleSessionImplTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Properties previousProperties;

    @Before
    public void setUp() throws IOException {
        previousProperties = (Properties) System.getProperties().clone();
        System.setProperty("karaf.etc", folder.newFolder("etc").getPath());
        System.setProperty("karaf.history", folder.newFile("karaf.history").getPath());
    }

    @After
    public void tearDown() {
        System.setProperties(previousProperties);
    }

    @Test(timeout = 30000)
    public void testSessionEndsWhenTerminalOutputFails() throws Exception {
        ThreadIO threadIO = EasyMock.createNiceMock(ThreadIO.class);
        EasyMock.replay(threadIO);
        CountDownLatch inputClosed = new CountDownLatch(1);
        // Input that never delivers data, and output that fails like a closed SSH channel
        InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                try {
                    inputClosed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return -1;
            }
        };
        OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("channel already closed");
            }
        };
        ExternalTerminal terminal = new ExternalTerminal("test", "xterm", in, out, StandardCharsets.UTF_8);
        try {
            SessionFactoryImpl sessionFactory = new SessionFactoryImpl(threadIO);
            Session session = sessionFactory.create(in, new PrintStream(out), new PrintStream(out),
                    new JLineTerminal(terminal), "UTF-8", null);
            Thread thread = new Thread(session, "test console");
            thread.setDaemon(true);
            thread.start();
            thread.join(10000);
            boolean alive = thread.isAlive();
            session.close();
            Assert.assertFalse("Console thread should end when the terminal can no longer be written", alive);
        } finally {
            inputClosed.countDown();
            terminal.close();
        }
    }

    @Test(timeout = 30000)
    public void testSessionEndsWhenTerminalIsClosedWhileReading() throws Exception {
        ThreadIO threadIO = EasyMock.createNiceMock(ThreadIO.class);
        EasyMock.replay(threadIO);
        CountDownLatch inputClosed = new CountDownLatch(1);
        // Healthy terminal: input that never delivers data, output that works
        InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                try {
                    inputClosed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return -1;
            }
        };
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExternalTerminal terminal = new ExternalTerminal("test", "xterm", in, out, StandardCharsets.UTF_8);
        SessionFactoryImpl sessionFactory = new SessionFactoryImpl(threadIO);
        CountDownLatch sessionClosed = new CountDownLatch(1);
        try {
            Session session = sessionFactory.create(in, new PrintStream(out), new PrintStream(out),
                    new JLineTerminal(terminal), "UTF-8", sessionClosed::countDown);
            Thread thread = new Thread(session, "test console");
            thread.setDaemon(true);
            thread.start();
            // Wait for the prompt: the console thread is now blocked in readLine()
            long deadline = System.currentTimeMillis() + 10000;
            while (!out.toString(StandardCharsets.UTF_8).contains(")> ") && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Assert.assertTrue("Console should show a prompt", out.toString(StandardCharsets.UTF_8).contains(")> "));
            // Close the terminal itself, as JLine's JVM shutdown hook does for the local console,
            // without going through session.close()
            terminal.close();
            thread.join(10000);
            boolean alive = thread.isAlive();
            session.close();
            Assert.assertFalse("Console thread should end when its terminal is closed", alive);
            Assert.assertEquals("Session should be closed when its terminal is closed", 0, sessionClosed.getCount());
            Assert.assertFalse("A closed terminal should not be reported as a command error",
                    out.toString(StandardCharsets.UTF_8).contains("Error executing command"));
        } finally {
            inputClosed.countDown();
            terminal.close();
            sessionFactory.stop();
        }
    }

    @Test(timeout = 30000)
    public void testSessionClosedBeforeRunEnds() throws Exception {
        ThreadIO threadIO = EasyMock.createNiceMock(ThreadIO.class);
        EasyMock.replay(threadIO);
        CountDownLatch inputClosed = new CountDownLatch(1);
        // Healthy terminal: input that never delivers data, output that works
        InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                try {
                    inputClosed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return -1;
            }
        };
        OutputStream out = new ByteArrayOutputStream();
        ExternalTerminal terminal = new ExternalTerminal("test", "xterm", in, out, StandardCharsets.UTF_8);
        SessionFactoryImpl sessionFactory = new SessionFactoryImpl(threadIO);
        try {
            Session session = sessionFactory.create(in, new PrintStream(out), new PrintStream(out),
                    new JLineTerminal(terminal), "UTF-8", null);
            // The SSH channel is destroyed after ShellImpl.start() returned, before the console thread runs
            session.close();
            Thread thread = new Thread(session, "test console");
            thread.setDaemon(true);
            thread.start();
            thread.join(10000);
            Assert.assertFalse("Console thread should end when the session was closed before it ran",
                    thread.isAlive());
        } finally {
            inputClosed.countDown();
            terminal.close();
            sessionFactory.stop();
        }
    }
}
