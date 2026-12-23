// The trip video's map, names and typefaces, as a Play asset pack: Play keeps
// it beside the app and sends it only to those who ask. See docs/Trip_film.md.
plugins {
    alias(libs.plugins.android.asset.pack)
}

assetPack {
    packName.set("filmmap")
    dynamicDelivery {
        deliveryType.set("on-demand")
    }
}
