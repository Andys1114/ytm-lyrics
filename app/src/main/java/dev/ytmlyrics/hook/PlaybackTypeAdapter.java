package dev.ytmlyrics.hook;

import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;

/** Adds the current item's raw type to the same metadata publication, without changing artist or ID. */
final class PlaybackTypeAdapter {
    private final XposedModule api;
    private final LyricsRuntime.Logger logger;
    private boolean warned;

    PlaybackTypeAdapter(XposedModule api, LyricsRuntime.Logger logger) {
        this.api = api;
        this.logger = logger;
    }

    void install(ClassLoader loader, HostProfile host) throws ReflectiveOperationException {
        HostPlaybackProfile profile = host.playback();
        Class<?> contributor = host.type(loader, profile.contributor());
        Class<?> publisher = host.type(loader, profile.publisher());
        Method typeReader = HostPlaybackType.endpointReader(loader, profile);
        Class<?> builder = host.type(loader, profile.metadataBuilder());
        Method write = builder.getDeclaredMethod("c", String.class, long.class);
        Method build = publisher.getDeclaredMethod(profile.metadataBuilderMethod());
        if (build.getReturnType() != builder || write.getReturnType() != void.class
                || !publisher.getDeclaredField(profile.contributorField()).getType().isAssignableFrom(contributor)) {
            throw new NoSuchMethodException("Unexpected host metadata builder");
        }
        write.setAccessible(true);
        api.hook(build).intercept(chain -> {
            Object result = chain.proceed();
            try {
                Object provider = HostPanelFactory.get(chain.getThisObject(), profile.contributorField());
                if (!contributor.isInstance(provider)) return result;
                Object queue = HostPanelFactory.call(HostPanelFactory.get(provider, "c"), profile.providerMethod());
                Object current = HostPanelFactory.call(queue, "l");
                write.invoke(result, HostPlaybackType.METADATA_KEY, (long) HostPlaybackType.wireType(current, typeReader));
            } catch (ReflectiveOperationException | RuntimeException error) {
                if (!warned) {
                    warned = true;
                    logger.write("播放类型读取失败，保留原有查询语义", error);
                }
            }
            return result;
        });
        logger.write(host.label() + " playback type hook installed", null);
    }
}
