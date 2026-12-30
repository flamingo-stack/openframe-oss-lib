package com.openframe.api.dto.me;

/**
 * The switches the frontend follows on {@code /me}.
 *
 * @param roles roles below Admin are on; false means today's UI
 */
public record MeFeaturesView(boolean roles) {
}
