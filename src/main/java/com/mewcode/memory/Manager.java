package com.mewcode.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolDefinition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.logging.Logger;

/** 编排两级记忆索引加载与异步 LLM 更新。 */
public final class Manager {
    private static final Logger LOG = Logger.getLogger(Manager.class.getName());
    private static final int MAX_INDEX_BYTES = 25 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Store projectStore;
    private final Store userStore;
    private final ReentrantLock updateLock = new ReentrantLock();
    private volatile Consumer<String> onIndexUpdated;
    private volatile LlmClient client;
    private volatile String model;

    public Manager(Path projectDirectory, Path userDirectory) {
        this(projectDirectory, userDirectory, null, "", ignored -> {
        });
    }

    public Manager(Path projectDirectory, Path userDirectory, LlmClient client, String model) {
        this(projectDirectory, userDirectory, client, model, ignored -> {
        });
    }

    public Manager(
            Path projectDirectory,
            Path userDirectory,
            LlmClient client,
            String model,
            Consumer<String> onIndexUpdated) {
        projectStore = new Store(projectDirectory);
        userStore = new Store(userDirectory);
        this.client = client;
        this.model = model == null ? "" : model;
        this.onIndexUpdated = onIndexUpdated == null ? ignored -> {
        } : onIndexUpdated;
    }

    public void setClient(LlmClient client, String model) {
        this.client = client;
        this.model = model == null ? "" : model;
    }

    public void setIndexUpdatedListener(Consumer<String> listener) {
        onIndexUpdated = listener == null ? ignored -> {
        } : listener;
    }

    public String loadIndex() {
        try {
            return truncate(join(projectStore.loadIndex(), userStore.loadIndex()));
        } catch (IOException exception) {
            LOG.warning("读取记忆索引失败：" + safeMessage(exception));
            return "";
        }
    }

    public MemoryListing listNotes() {
        updateLock.lock();
        try {
            List<MemoryEntry> entries = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            addNotes(projectStore, MemoryScope.PROJECT, entries, warnings);
            addNotes(userStore, MemoryScope.USER, entries, warnings);
            entries.sort(Comparator
                    .comparingInt((MemoryEntry entry) -> entry.scope().ordinal())
                    .thenComparing(entry -> entry.note().updated(), Comparator.reverseOrder()));
            return new MemoryListing(entries, warnings);
        } finally {
            updateLock.unlock();
        }
    }

    public List<String> loadedFileNames() {
        updateLock.lock();
        try {
            List<String> files = new ArrayList<>();
            files.addAll(projectStore.listFileNames());
            files.addAll(userStore.listFileNames());
            return List.copyOf(files);
        } catch (IOException exception) {
            LOG.warning("读取记忆文件列表失败：" + safeMessage(exception));
            return List.of();
        } finally {
            updateLock.unlock();
        }
    }

    public boolean deleteNote(MemoryEntry entry) {
        if (entry == null) {
            return false;
        }
        updateLock.lock();
        try {
            Store store = entry.scope() == MemoryScope.PROJECT ? projectStore : userStore;
            boolean deleted = store.deleteNote(entry.note().filename());
            if (deleted) {
                onIndexUpdated.accept(loadIndex());
            }
            return deleted;
        } catch (IOException exception) {
            LOG.warning("删除长期记忆失败：" + safeMessage(exception));
            return false;
        } finally {
            updateLock.unlock();
        }
    }

    public void updateAsync(List<Message> recentMessages) {
        updateAsync(recentMessages, new CancellationToken());
    }

    public void updateAsync(List<Message> recentMessages, CancellationToken cancellation) {
        List<Message> snapshot = recentMessages == null ? List.of() : List.copyOf(recentMessages);
        if (snapshot.isEmpty() || client == null || cancellation == null || cancellation.isCancelled()) {
            return;
        }
        Thread.ofVirtual().name("mewcode-memory-update").start(() -> update(snapshot, cancellation));
    }

    private void update(List<Message> recentMessages, CancellationToken cancellation) {
        updateLock.lock();
        try {
            if (cancellation.isCancelled()) {
                return;
            }
            LlmClient currentClient = client;
            if (currentClient == null) {
                return;
            }
            List<UpdateAction> actions = requestActions(currentClient, recentMessages, cancellation);
            if (actions.isEmpty()) {
                return;
            }
            List<UpdateAction> projectActions = new ArrayList<>();
            List<UpdateAction> userActions = new ArrayList<>();
            for (UpdateAction action : actions) {
                if (action == null) {
                    continue;
                }
                if ("project".equals(action.level())) {
                    projectActions.add(action);
                } else if ("user".equals(action.level())) {
                    userActions.add(action);
                } else {
                    LOG.warning("忽略未知记忆层级：" + action.level());
                }
            }
            if (!projectActions.isEmpty()) {
                projectStore.apply(projectActions);
            }
            if (!userActions.isEmpty()) {
                userStore.apply(userActions);
            }
            onIndexUpdated.accept(loadIndex());
        } catch (Exception exception) {
            LOG.warning("更新长期记忆失败：" + safeMessage(exception));
        } finally {
            updateLock.unlock();
        }
    }

    private List<UpdateAction> requestActions(
            LlmClient currentClient,
            List<Message> recentMessages,
            CancellationToken cancellation)
            throws Exception {
        ConversationManager request = new ConversationManager();
        request.addUserMessage(PromptTemplates.updateRequest(
                recentMessages,
                projectStore.loadIndex(),
                userStore.loadIndex()));
        BlockingQueue<StreamEvent> events = currentClient.stream(
                request,
                List.<ToolDefinition>of(),
                List.of(PromptTemplates.UPDATE_SYSTEM),
                cancellation);
        StringBuilder reply = new StringBuilder();
        while (true) {
            if (cancellation.isCancelled()) {
                return List.of();
            }
            StreamEvent event = events.poll(100, TimeUnit.MILLISECONDS);
            if (event == null) {
                continue;
            }
            if (event instanceof StreamEvent.TextDelta text) {
                reply.append(text.text());
            } else if (event instanceof StreamEvent.StreamEnd) {
                return JSON.readValue(reply.toString(), new TypeReference<List<UpdateAction>>() {
                });
            } else if (event instanceof StreamEvent.Error error) {
                throw new IOException(error.message(), error.cause());
            }
        }
    }

    private static void addNotes(
            Store store,
            MemoryScope scope,
            List<MemoryEntry> entries,
            List<String> warnings) {
        try {
            StoreListing listing = store.listNotes();
            for (Note note : listing.notes()) {
                entries.add(new MemoryEntry(scope, note));
            }
            warnings.addAll(listing.warnings());
        } catch (IOException exception) {
            warnings.add(scope.label() + "记忆无法读取。");
        }
    }

    private static String join(String project, String user) {
        if (project.isBlank()) {
            return user;
        }
        if (user.isBlank()) {
            return project;
        }
        return project.stripTrailing() + "\n\n" + user.stripLeading();
    }

    private static String truncate(String text) {
        if (text.getBytes(StandardCharsets.UTF_8).length <= MAX_INDEX_BYTES) {
            return text;
        }
        String suffix = "\n(index truncated)";
        int limit = MAX_INDEX_BYTES - suffix.getBytes(StandardCharsets.UTF_8).length;
        StringBuilder result = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            String character = new String(Character.toChars(codePoint));
            int characterBytes = character.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + characterBytes > limit) {
                break;
            }
            result.append(character);
            bytes += characterBytes;
            offset += Character.charCount(codePoint);
        }
        return result.append(suffix).toString();
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
