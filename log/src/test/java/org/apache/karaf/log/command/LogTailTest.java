/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 */
package org.apache.karaf.log.command;

import java.util.concurrent.atomic.AtomicBoolean;

import junit.framework.TestCase;

import org.apache.karaf.log.core.LogService;
import org.easymock.EasyMock;
import org.ops4j.pax.logging.spi.PaxAppender;

public class LogTailTest extends TestCase {

    public void testCleanupWhenRestoringLevelFails() {
        LogService service = EasyMock.createMock(LogService.class);
        PaxAppender appender = EasyMock.createMock(PaxAppender.class);
        AtomicBoolean stopped = new AtomicBoolean();

        service.setLevel("org.apache.sshd", "INFO");
        EasyMock.expectLastCall().andThrow(new IllegalStateException("ConfigAdmin unavailable"));
        service.removeAppender(appender);
        EasyMock.replay(service);

        LogTail.restoreLevelAndRemoveAppender(service, appender, "INFO", () -> stopped.set(true));

        EasyMock.verify(service);
        assertTrue(stopped.get());
    }
}
