package de.yamayaki.cesium.accessor;

/**
 * Implemented by Cesium's compatibility mixin on C2ME's chunk IO worker. Lets Cesium stop the C2ME
 * vanilla-region-files backend as soon as Cesium takes over the worker, so it never opens or writes
 * Anvil region files behind Cesium's back.
 */
public interface C2MECompat {
    void cesium$detachC2MEBackend();
}
