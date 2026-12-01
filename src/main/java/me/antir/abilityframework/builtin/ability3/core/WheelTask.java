package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * A fire-and-forget delayed op on the global timing wheel (design doc 6.3). Tasks hold
 * entity Refs themselves; the engine's Ref validity makes "the caster died before the
 * delayed hit" one safe isValid() branch inside the task.
 */
@FunctionalInterface
public interface WheelTask
{
    void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long tick);
}
