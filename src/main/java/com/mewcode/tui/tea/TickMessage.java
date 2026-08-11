package com.mewcode.tui.tea;

import java.time.Instant;

public record TickMessage(Instant now) implements Message {
}
