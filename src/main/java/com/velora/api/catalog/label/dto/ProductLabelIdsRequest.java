package com.velora.api.catalog.label.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Label ids in the order wanted, or product ids to put under a label. */
public record ProductLabelIdsRequest(@NotEmpty @Size(max = 200) List<@NotNull Long> ids) {
}
