package anarchy.minesky.core.impl.guard.fog;

final class FogPairState {

    boolean visible = true;
    int ticksOutOfSight;
    int hiddenEntityId = -1;
    boolean nametagSpawned;
    int floatingTagId;
    int floatGeneration;
    boolean floatPending;
    boolean locatorHidden;
    int nametagCooldown;
    double nametagX;
    double nametagY;
    double nametagZ;
}
