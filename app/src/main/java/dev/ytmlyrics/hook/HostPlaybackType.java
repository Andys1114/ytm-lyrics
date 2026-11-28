package dev.ytmlyrics.hook;

import dev.ytmlyrics.core.Song;
import java.lang.reflect.Method;

/** Host music-video enum; its wire numbers are not Song enum ordinals. */
final class HostPlaybackType {
    static final String METADATA_KEY = "dev.ytmlyrics.PLAYBACK_TYPE";
    private HostPlaybackType() {}

    static Song.PlaybackType decode(long value) {
        // anux: ATV=1 and PRIVATELY_OWNED_TRACK=6 satisfy the host's ifa.a(anux) predicate.
        // OMV=2 and UGC=3 explicitly identify music videos. Other categories are
        // not assumed to be videos, including podcasts, livestreams and GATV.
        if (value == 1 || value == 6) return Song.PlaybackType.AUDIO;
        if (value == 2 || value == 3) return Song.PlaybackType.VIDEO;
        return Song.PlaybackType.UNKNOWN;
    }

    static Method endpointReader(ClassLoader loader, HostPlaybackProfile profile) throws ReflectiveOperationException {
        Method reader = Class.forName(profile.reader(), false, loader)
                .getDeclaredMethod(profile.readerMethod(), Class.forName(profile.endpoint(), false, loader));
        if (!java.lang.reflect.Modifier.isStatic(reader.getModifiers())
                || reader.getReturnType().getMethod("getNumber").getReturnType() != int.class) {
            throw new NoSuchMethodException("Unexpected playback type reader");
        }
        reader.setAccessible(true);
        return reader;
    }

    /** Reads the item's selected endpoint, including hxq's current audio/video counterpart. */
    static int wireType(Object item, Method endpointReader) throws ReflectiveOperationException {
        if (item == null || endpointReader == null) return 0;
        // The selected descriptor's b field is the endpoint, including audio/video counterparts.
        Object descriptor = HostPanelFactory.call(item, "n");
        if (descriptor == null) return 0;
        Object endpoint = HostPanelFactory.get(descriptor, "b");
        if (endpoint == null) return 0;
        Object type = endpointReader.invoke(null, endpoint);
        return type == null ? 0 : ((Number) HostPanelFactory.call(type, "getNumber")).intValue();
    }
}
