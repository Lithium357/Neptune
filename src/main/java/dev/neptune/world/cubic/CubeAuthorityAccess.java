package dev.neptune.world.cubic;

/** World-local attachment; absent on all ordinary worlds until explicitly activated. */
public interface CubeAuthorityAccess {
    CubeWorldAuthority neptune$cubeAuthority();
    void neptune$cubeAuthority(CubeWorldAuthority authority);
}
