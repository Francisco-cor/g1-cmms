package com.g1.cmms.shared;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record CursorPage<T>(List<T> items, @Nullable String nextCursor, int limit) {}
