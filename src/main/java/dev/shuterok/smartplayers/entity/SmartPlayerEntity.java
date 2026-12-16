package dev.shuterok.smartplayers.entity;

import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcPathfindingEngine;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public class SmartPlayerEntity extends PathfinderMob implements net.tslat.smartbrainlib.api.SmartBrainOwner<SmartPlayerEntity> {
    private int groupId = -1;
    private String npcName = "Player";
    private BlockPos targetLog;
    private int choppingTicks;
    private long nextResourceSearch;
    private boolean smartPlayersEquipmentInitialized;
    private long nextAmbientAction;
    // Keep several failed resource anchors at once. A single rejected position lets
    // two unreachable trees alternate forever as each rejection overwrites the last.
    private final Map<BlockPos, Long> rejectedTargetLogs = new LinkedHashMap<>();
    private ItemEntity pickupTarget;
    private long nextItemPickupSearch;
    private BlockPos monitoredNavigationTarget;
    private double bestNavigationTargetDistance = Double.POSITIVE_INFINITY;
    private long lastNavigationProgressTick;
    private BlockPos pathfindingGoal;
    private BlockPos navigationWatchTarget;
    private BlockPos navigationWorkTarget;
    private int navigationWorkTicks;
    private String lastNavigationFailure = "";
    private long lastSmartBrainTick = Long.MIN_VALUE;
    // Persistent one-cell route-recovery target used only when vanilla cannot create
    // a path for a world-validated adjacent A* step.
    private BlockPos validatedNavigationTarget;
    private double validatedNavigationSpeed = 1.0D;

    public SmartPlayerEntity(EntityType<? extends SmartPlayerEntity> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        disableEquipmentDrops();
        this.xpReward = 4;
    }

    private void disableEquipmentDrops() {
        this.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
        this.setDropChance(EquipmentSlot.OFFHAND, 0.0F);
        this.setDropChance(EquipmentSlot.HEAD, 0.0F);
        this.setDropChance(EquipmentSlot.CHEST, 0.0F);
        this.setDropChance(EquipmentSlot.LEGS, 0.0F);
        this.setDropChance(EquipmentSlot.FEET, 0.0F);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 24.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.29D)
                .add(Attributes.ATTACK_DAMAGE, 3.0D)
                .add(Attributes.FOLLOW_RANGE, 48.0D);
    }

    @Override
    public boolean usesCachedBehaviours() {
        // This entity's SBL memories include dynamically assembled combat sensor state.
        // Recompute the complete memory set rather than inheriting an early EntityType cache.
        return false;
    }

    @Override
    public java.util.List<? extends net.tslat.smartbrainlib.api.core.sensor.ExtendedSensor<?>>
    getSensors(SmartPlayerEntity owner) {
        // SBL's sensor predicts which projectiles will cross the NPC hitbox in the next few ticks.
        // The brain ticks this independently of the slower strategic planner cadence.
        return java.util.List.of(new net.tslat.smartbrainlib.api.core.sensor.custom.IncomingProjectilesSensor<SmartPlayerEntity>()
                .detectionRadius(16.0F)
                .scanRate(3)
                .setPredicate((entity, projectile) -> !projectile.onGround()
                        && !projectile.horizontalCollision && !projectile.verticalCollision
                        && entity.getBoundingBox().clip(projectile.position(),
                                projectile.position().add(projectile.getDeltaMovement().scale(18.0D))).isPresent()));
    }

    @Override
    public java.util.List<? extends net.minecraft.world.entity.ai.behavior.BehaviorControl<?>>
    getAlwaysRunningBehaviours(SmartPlayerEntity owner) {
        return java.util.List.of(new dev.shuterok.smartplayers.ai.NpcProjectileEvasionBehaviour());
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new dev.shuterok.smartplayers.ai.NpcTacticalMeleeAttackGoal(this, 1.15D, false));
        // Autonomous movement is scheduled by LiveNpcBrain so it cannot fight task navigation.
        this.goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 12.0F));
        this.goalSelector.addGoal(4, new RandomLookAroundGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
    }

    @Override
    public void tick() {
        super.tick();
        continueValidatedNavigation();
        // Some custom entity categories do not receive Mob's normal server AI callback.
        // SmartBrainLib marks its own per-entity tick from the CORE reflex; only provide
        // a fallback brain tick when the automatic Mob mixin did not run it this tick.
        if (!this.level().isClientSide() && this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel
                && this.getBrain() instanceof net.tslat.smartbrainlib.api.internal.SmartBrain<?> smartBrain) {
            // SmartPlayerEntity uses MobCategory.MISC. Tick SBL sensors directly as a
            // fallback; ExtendedSensor's own scan-rate guard prevents duplicate scans
            // when the library's regular Mob brain tick already ran.
            @SuppressWarnings({"rawtypes", "unchecked"})
            net.tslat.smartbrainlib.api.internal.SmartBrain rawBrain = smartBrain;
            for (Object sensor : rawBrain.getSensors()) {
                ((net.tslat.smartbrainlib.api.core.sensor.ExtendedSensor)sensor).tick(serverLevel, this);
            }
            if (this.lastSmartBrainTick != serverLevel.getGameTime()) {
                dev.shuterok.smartplayers.ai.NpcProjectileEvasionBehaviour.runReflex(this);
            }
        }
        // Vanilla look goals run inside super.tick(). Reassert the active work target
        // afterwards so nearby players/random idle looks cannot make a working NPC
        // appear to abandon its resource or construction destination.
        if (!this.level().isClientSide() && this.targetLog != null) {
            this.getLookControl().setLookAt(this.targetLog.getX() + 0.5D,
                    this.targetLog.getY() + 0.5D, this.targetLog.getZ() + 0.5D);
        }
        // Spread the 100 live brains across the ten-tick cadence instead of making
        // every NPC request path searches on the same server tick.
        if (!this.level().isClientSide() && !this.isNoAi()
                && Math.floorMod(this.level().getGameTime()
                + this.getUUID().getLeastSignificantBits(), 10L) == 0L) {
            LiveNpcBrain.tick(this);
        }
    }

    public void initializeProfile(String name, int groupId) {
        disableEquipmentDrops();
        this.npcName = name;
        this.groupId = groupId;
        this.setCustomName(Component.literal(name));
        this.setCustomNameVisible(true);
        this.setPersistenceRequired();
    }

    /** Marks that SmartBrainLib's CORE behaviour has ticked this NPC for the given server tick. */
    public void markSmartBrainTick(long tick) {
        this.lastSmartBrainTick = tick;
    }

    public boolean isSmartPlayersEquipmentInitialized() {
        return smartPlayersEquipmentInitialized;
    }

    public void setSmartPlayersEquipmentInitialized(boolean initialized) {
        this.smartPlayersEquipmentInitialized = initialized;
    }

    public int getGroupId() {
        return groupId;
    }

    public String getNpcName() {
        return npcName;
    }

    public BlockPos getTargetLog() {
        return targetLog;
    }

    public void setTargetLog(BlockPos targetLog) {
        BlockPos next = targetLog == null ? null : targetLog.immutable();
        boolean changed = this.targetLog == null ? next != null
                : next == null || !this.targetLog.equals(next);
        if (changed) {
            resetNavigationProgress();
            this.choppingTicks = 0;
        }
        this.targetLog = next;
    }

    public int getChoppingTicks() {
        return choppingTicks;
    }

    public int incrementChoppingTicks() {
        return ++this.choppingTicks;
    }

    public long getNextResourceSearch() {
        return nextResourceSearch;
    }

    public void setNextResourceSearch(long nextResourceSearch) {
        this.nextResourceSearch = nextResourceSearch;
    }

    public long getNextAmbientAction() {
        return nextAmbientAction;
    }

    public void setNextAmbientAction(long nextAmbientAction) {
        this.nextAmbientAction = nextAmbientAction;
    }

    public boolean isRejectedTargetLog(BlockPos position, long gameTime) {
        if (position == null || rejectedTargetLogs.isEmpty()) return false;
        rejectedTargetLogs.entrySet().removeIf(entry -> entry.getValue() <= gameTime);
        return rejectedTargetLogs.containsKey(position);
    }

    public void rejectTargetLog(BlockPos position, long retryAt) {
        if (position == null) return;
        rejectedTargetLogs.put(position.immutable(), Math.max(0L, retryAt));
        // Bound transient per-entity memory while remembering enough failed candidates
        // to prevent repeatedly cycling between a handful of blocked trees.
        while (rejectedTargetLogs.size() > 32) {
            Iterator<BlockPos> oldest = rejectedTargetLogs.keySet().iterator();
            if (!oldest.hasNext()) break;
            oldest.next();
            oldest.remove();
        }
    }

    public ItemEntity getPickupTarget() {
        return pickupTarget;
    }

    public void setPickupTarget(ItemEntity pickupTarget) {
        if (this.pickupTarget != pickupTarget) resetNavigationProgress();
        this.pickupTarget = pickupTarget;
    }

    public long getNextItemPickupSearch() {
        return nextItemPickupSearch;
    }

    public void setNextItemPickupSearch(long nextItemPickupSearch) {
        this.nextItemPickupSearch = nextItemPickupSearch;
    }

    public boolean isNavigationStuck(BlockPos target, long gameTime) {
        if (target == null) {
            resetNavigationProgress();
            return false;
        }
        BlockPos watched = target.immutable();
        Vec3 targetCenter = new Vec3(watched.getX() + 0.5D,
                watched.getY() + 0.5D, watched.getZ() + 0.5D);
        double currentDistance = Math.sqrt(position().distanceToSqr(targetCenter));
        if (monitoredNavigationTarget == null || !monitoredNavigationTarget.equals(watched)) {
            monitoredNavigationTarget = watched;
            bestNavigationTargetDistance = currentDistance;
            lastNavigationProgressTick = gameTime;
            return false;
        }

        // Movement by itself is not progress: mobs can oscillate or walk circles while
        // staying the same distance from their waypoint. Refresh the watchdog only when
        // the distance to the actual waypoint meaningfully decreases.
        if (currentDistance + 0.02D < bestNavigationTargetDistance) {
            bestNavigationTargetDistance = currentDistance;
            lastNavigationProgressTick = gameTime;
            return false;
        }
        return gameTime - lastNavigationProgressTick >= 60L;
    }

    public void resetNavigationProgress() {
        monitoredNavigationTarget = null;
        bestNavigationTargetDistance = Double.POSITIVE_INFINITY;
        lastNavigationProgressTick = 0L;
    }

    public BlockPos getPathfindingGoal() {
        return pathfindingGoal;
    }

    public void setPathfindingGoal(BlockPos goal) {
        BlockPos next = goal == null ? null : goal.immutable();
        if (pathfindingGoal == null ? next != null : !pathfindingGoal.equals(next)) {
            pathfindingGoal = next;
            clearValidatedNavigationTarget();
            setNavigationWatchTarget(next);
            resetNavigationWork();
        }
    }

    /** Starts a persistent MoveControl target for one adjacent edge already validated by A*. */
    public void setValidatedNavigationTarget(BlockPos target, double speed) {
        this.validatedNavigationTarget = target == null ? null : target.immutable();
        this.validatedNavigationSpeed = Math.max(0.1D, Math.min(2.0D, speed));
    }

    public void clearValidatedNavigationTarget() {
        this.validatedNavigationTarget = null;
    }

    private void continueValidatedNavigation() {
        if (this.level().isClientSide() || validatedNavigationTarget == null) return;
        // A newly accepted vanilla path is authoritative; never fight it with the fallback.
        net.minecraft.world.level.pathfinder.Path path = this.getNavigation().getPath();
        if (path != null && !this.getNavigation().isDone()) {
            clearValidatedNavigationTarget();
            return;
        }
        BlockPos target = validatedNavigationTarget;
        if (!(this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)
                || !NpcPathfindingEngine.isSafeNavigationStep(serverLevel, target)
                || !NpcPathfindingEngine.isSafeNavigationStep(serverLevel, this.blockPosition())) {
            // Terrain can change after A* planned this edge (for example flowing water,
            // a newly placed block or a fire update). Drop the stale edge immediately;
            // the next strategic tick replans against the live world state.
            clearValidatedNavigationTarget();
            return;
        }
        double dx = target.getX() + 0.5D - this.getX();
        double dz = target.getZ() + 0.5D - this.getZ();
        double dy = target.getY() - this.getY();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        if (horizontalDistance <= 0.18D && Math.abs(dy) <= 0.65D) {
            clearValidatedNavigationTarget();
            return;
        }

        // SMART_PLAYER uses MobCategory.MISC so it does not participate in normal
        // mob-spawn/cap accounting. In this category its MoveControl operation is not
        // guaranteed to be serviced by the ordinary mob AI step. Apply only the
        // already-validated adjacent horizontal correction through Entity.move(),
        // which still performs Minecraft's collision resolution every server tick.
        if (horizontalDistance > 1.0E-4D) {
            double stepLength = Math.min(0.12D * validatedNavigationSpeed, horizontalDistance);
            double moveX = dx / horizontalDistance * stepLength;
            double moveZ = dz / horizontalDistance * stepLength;
            net.minecraft.world.phys.Vec3 movement =
                    new net.minecraft.world.phys.Vec3(moveX, 0.0D, moveZ);
            if (this.level().noCollision(this, this.getBoundingBox().move(movement))) {
                this.move(net.minecraft.world.entity.MoverType.SELF, movement);
            } else {
                // A new obstruction invalidates this one-cell fallback. The brain will
                // run A* again and select another adjacent edge rather than pushing through.
                clearValidatedNavigationTarget();
            }
        }
    }

    /**
     * Final work goals may span hundreds of blocks, while navigation executes one
     * reachable segment at a time. Watch the active segment so a legitimate detour
     * does not look stuck merely because it temporarily moves away from the final goal.
     */
    public BlockPos getNavigationWatchTarget() {
        return navigationWatchTarget == null ? pathfindingGoal : navigationWatchTarget;
    }

    public void setNavigationWatchTarget(BlockPos target) {
        BlockPos next = target == null ? null : target.immutable();
        if (navigationWatchTarget == null ? next != null : !navigationWatchTarget.equals(next)) {
            navigationWatchTarget = next;
            resetNavigationProgress();
            resetNavigationWork();
        }
    }

    public int incrementNavigationWorkTicks(BlockPos target) {
        BlockPos next = target == null ? null : target.immutable();
        if (navigationWorkTarget == null ? next != null : !navigationWorkTarget.equals(next)) {
            navigationWorkTarget = next;
            navigationWorkTicks = 0;
        }
        return ++navigationWorkTicks;
    }

    public void resetNavigationWork() {
        navigationWorkTarget = null;
        navigationWorkTicks = 0;
    }

    /** Retains the latest concrete route failure across later scouting/task messages. */
    public String getLastNavigationFailure() {
        return lastNavigationFailure;
    }

    public void setLastNavigationFailure(String reason) {
        lastNavigationFailure = reason == null ? "" : reason;
    }

    public boolean canPickUpLoot() {
        // LiveNpcBrain owns all ground-item collection and applies the usefulness filter.
        // Disable vanilla Mob pickup so it cannot bypass policy or desync the profile inventory.
        return false;
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        output.putInt("SmartPlayersGroup", this.groupId);
        output.putString("SmartPlayersName", this.npcName);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        disableEquipmentDrops();
        this.smartPlayersEquipmentInitialized = !this.getMainHandItem().isEmpty()
                || !this.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                || !this.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                || !this.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                || !this.getItemBySlot(EquipmentSlot.FEET).isEmpty();
        this.groupId = input.getIntOr("SmartPlayersGroup", -1);
        this.npcName = input.getStringOr("SmartPlayersName", "Player");
        if (!this.npcName.isBlank()) {
            this.setCustomName(Component.literal(this.npcName));
            this.setCustomNameVisible(true);
        }
        this.setPersistenceRequired();
    }
}
