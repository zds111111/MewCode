package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.Message;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;

/** JSONL 会话追加写入器。 */
public final class Writer implements Closeable {
    private static final Logger LOG = Logger.getLogger(Writer.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();

    private final FileChannel channel;
    private final BufferedWriter out;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean firstMessage;
    private volatile String model = "";

    private Writer(Path file, boolean createDirectories) throws IOException {
        if (createDirectories) {
            Files.createDirectories(file.getParent());
        }
        if (!Files.isRegularFile(file) && !createDirectories) {
            throw new IOException("会话存档不存在：" + file);
        }
        boolean empty = !Files.exists(file) || Files.size(file) == 0;
        channel = FileChannel.open(
                file,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        out = new BufferedWriter(Channels.newWriter(channel, StandardCharsets.UTF_8));
        firstMessage = new AtomicBoolean(empty);
    }

    public static Writer create(Path sessionDirectory) throws IOException {
        return new Writer(sessionDirectory.resolve("conversation.jsonl"), true);
    }

    public static Writer open(Path sessionDirectory) throws IOException {
        return new Writer(sessionDirectory.resolve("conversation.jsonl"), false);
    }

    public void setModel(String model) {
        this.model = model == null ? "" : model;
    }

    public void onAppend(Message message) {
        try {
            append(message, model, firstMessage.getAndSet(false));
        } catch (IOException exception) {
            LOG.warning("写入会话存档失败：" + safeMessage(exception));
        }
    }

    public void onReplace(List<Message> messages) {
        try {
            writeCompactMarker();
            appendAll(messages);
        } catch (IOException exception) {
            LOG.warning("写入压缩后的会话存档失败：" + safeMessage(exception));
        }
    }

    public void append(Message message, String model, boolean isFirst) throws IOException {
        write(Entry.message(message, isFirst && model != null && !model.isBlank() ? model : null));
    }

    public void writeCompactMarker() throws IOException {
        write(Entry.compactMarker());
    }

    public void appendAll(List<Message> messages) throws IOException {
        for (Message message : messages) {
            append(message, null, false);
        }
    }

    private void write(Entry entry) throws IOException {
        lock.lock();
        try {
            out.write(JSON.writeValueAsString(entry));
            out.newLine();
            out.flush();
            channel.force(true);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() throws IOException {
        lock.lock();
        try {
            out.close();
        } finally {
            lock.unlock();
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
