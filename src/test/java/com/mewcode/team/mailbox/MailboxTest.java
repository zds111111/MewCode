package com.mewcode.team.mailbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailboxTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void writesReadsAndMarksMessagesAsRead() throws Exception {
        Mailbox mailbox = new Mailbox(temporaryDirectory.resolve("mailbox"));
        mailbox.write("agent-1", new Message("lead", "hello", 0, false, "", MessageType.TEXT, "", null));

        List<Message> messages = mailbox.read("agent-1");
        assertEquals(1, messages.size());
        assertEquals("hello", messages.getFirst().text());
        assertTrue(messages.getFirst().timestamp() > 0);

        ReadUnreadResult unread = mailbox.readUnread("agent-1");
        assertEquals(List.of(0), unread.indices());
        mailbox.markRead("agent-1", unread.indices());
        assertTrue(mailbox.read("agent-1").getFirst().read());
    }

    @Test
    void keepsAllConcurrentWrites() throws Exception {
        Mailbox mailbox = new Mailbox(temporaryDirectory.resolve("mailbox"));
        int writerCount = 10;
        CountDownLatch ready = new CountDownLatch(writerCount);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int index = 0; index < writerCount; index++) {
                int messageNumber = index;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    mailbox.write(
                            "agent-1",
                            new Message("lead", "message-" + messageNumber, 0, false, "", MessageType.TEXT, "", null));
                    return null;
                }));
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS));
            start.countDown();
            for (var future : futures) {
                future.get(3, TimeUnit.SECONDS);
            }
        }

        assertEquals(writerCount, mailbox.read("agent-1").size());
    }
}
