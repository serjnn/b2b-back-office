package com.corpbank.common.pagination;

import java.util.List;

/**
 * Cursor-based pagination envelope avoiding SQL OFFSET performance degradation on large corporate tables.
 */
public record CursorPageResponse<T>(
        List<T> items,
        String nextCursor,
        boolean hasNext
) {

    public CursorPageResponse {
        items = items != null ? List.copyOf(items) : List.of();
    }
}
