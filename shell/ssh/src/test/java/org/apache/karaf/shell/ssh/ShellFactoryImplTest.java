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
package org.apache.karaf.shell.ssh;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.karaf.shell.api.console.Session;
import org.apache.karaf.shell.api.console.SessionFactory;
import org.apache.karaf.shell.api.console.Terminal;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.apache.sshd.server.session.ServerSession;
import org.easymock.EasyMock;
import org.junit.Assert;
import org.junit.Test;

public class ShellFactoryImplTest {

    @Test
    public void testDestroyClosesConsoleSession() throws Exception {
        CountDownLatch consoleStarted = new CountDownLatch(1);
        CountDownLatch consoleClosed = new CountDownLatch(1);
        CountDownLatch consoleFinished = new CountDownLatch(1);

        // Simulate a console that runs until its session is closed, like one running log:tail or less
        Session session = EasyMock.createMock(Session.class);
        // close() comes from another thread while run() is still blocked in its answer
        EasyMock.makeThreadSafe(session, false);
        session.put(EasyMock.anyString(), EasyMock.anyObject());
        EasyMock.expectLastCall().anyTimes();
        session.run();
        EasyMock.expectLastCall().andAnswer(() -> {
            consoleStarted.countDown();
            consoleClosed.await(60, TimeUnit.SECONDS);
            consoleFinished.countDown();
            return null;
        });
        session.close();
        EasyMock.expectLastCall().andAnswer(() -> {
            consoleClosed.countDown();
            return null;
        }).once();

        SessionFactory sessionFactory = EasyMock.createMock(SessionFactory.class);
        EasyMock.expect(sessionFactory.create(
                EasyMock.anyObject(InputStream.class),
                EasyMock.anyObject(PrintStream.class),
                EasyMock.anyObject(PrintStream.class),
                EasyMock.anyObject(Terminal.class),
                EasyMock.anyString(),
                EasyMock.anyObject(Runnable.class)))
                .andReturn(session);

        Map<String, String> env = Map.of(Environment.ENV_TERM, "xterm", Environment.ENV_COLUMNS, "80",
                Environment.ENV_LINES, "24");
        Environment environment = EasyMock.createNiceMock(Environment.class);
        EasyMock.expect(environment.getEnv()).andReturn(env).anyTimes();
        EasyMock.expect(environment.getPtyModes()).andReturn(Collections.emptyMap()).anyTimes();

        ExitCallback exitCallback = EasyMock.createMock(ExitCallback.class);
        exitCallback.onExit(0);
        EasyMock.expectLastCall().once();

        ChannelSession channelSession = EasyMock.createMock(ChannelSession.class);
        ServerSession serverSession = EasyMock.createMock(ServerSession.class);
        EasyMock.expect(channelSession.getServerSession()).andReturn(serverSession);
        EasyMock.expect(serverSession.getAttribute(KarafJaasAuthenticator.SUBJECT_ATTRIBUTE_KEY)).andReturn(null);
        EasyMock.expect(serverSession.close(true)).andReturn(null);

        EasyMock.replay(session, sessionFactory, environment, exitCallback, channelSession, serverSession);

        Command shell = new ShellFactoryImpl(sessionFactory).createShell(channelSession);
        shell.setInputStream(new ByteArrayInputStream(new byte[0]));
        shell.setOutputStream(new ByteArrayOutputStream());
        shell.setErrorStream(new ByteArrayOutputStream());
        shell.setExitCallback(exitCallback);
        shell.start(channelSession, environment);

        Assert.assertTrue("Console should have started", consoleStarted.await(5, TimeUnit.SECONDS));

        // Simulate the SSH channel going away (client disconnect, idle timeout)
        shell.destroy(channelSession);

        Assert.assertTrue("Console session should have been closed and its thread finished",
                consoleFinished.await(5, TimeUnit.SECONDS));
        EasyMock.verify(session, exitCallback, serverSession);
    }
}
