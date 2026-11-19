package dev.ytmlyrics.hook;

import android.content.Context;
import android.media.session.MediaSession;
import dev.ytmlyrics.core.QueuePlan;
import dev.ytmlyrics.core.Song;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Reads the host's published queue in playback order, not catalog or screen order. */
final class QueueAdapter {
    private final XposedModule api;
    private final LyricsRuntime runtime;
    private final LyricsRuntime.Logger logger;
    private boolean warned;
    QueueAdapter(XposedModule api,LyricsRuntime runtime,LyricsRuntime.Logger logger){this.api=api;this.runtime=runtime;this.logger=logger;}
    void install(ClassLoader loader, HostProfile host) throws ReflectiveOperationException {
        HostPlaybackProfile profile=host.playback();
        Class<?> publisher=host.type(loader,profile.queuePublisher());
        Class<?> metadata=host.type(loader,profile.queueItemMetadata());
        Method publish=publisher.getDeclaredMethod("j");
        if (publish.getReturnType()!=void.class || publisher.getDeclaredField("j").getType()!=Context.class
                || metadata.getMethod("h").getReturnType()!=String.class
                || metadata.getMethod("g").getReturnType()!=String.class) {
            throw new NoSuchMethodException("Unexpected host queue publisher");
        }
        Method typeReader=null;
        try { typeReader=HostPlaybackType.endpointReader(loader,profile); }
        catch (ReflectiveOperationException | LinkageError error) {
            logger.write("预载队列不读取播放类型，继续使用曲目元数据",error);
        }
        Method reader=typeReader;
        api.hook(publish).intercept(chain->{
            Object result=chain.proceed();
            try{read(chain.getThisObject(),metadata,profile,reader);}
            catch(ReflectiveOperationException|RuntimeException error){
                if(!warned){warned=true;logger.write("播放队列读取失败，保留当前歌曲查询",error);}
            }
            return result;
        });
        logger.write(host.label()+" playlist preload hook installed",null);
    }
    private void read(Object publisher,Class<?> metadata,HostPlaybackProfile profile,Method typeReader) throws ReflectiveOperationException {
        Context context=(Context)HostPanelFactory.get(publisher,"j");
        Object owner=HostPanelFactory.call(HostPanelFactory.get(publisher,"c"),profile.providerMethod());
        Object compat=HostPanelFactory.get(owner,profile.sessionField());
        if(compat==null)return;
        MediaSession session=(MediaSession)HostPanelFactory.get(HostPanelFactory.get(compat,"c"),"a");
        var published=session.getController().getQueue();
        if(published==null || published.isEmpty()){runtime.queue(context,session,List.of());return;}
        var wanted=new HashSet<Long>();for(var entry:published)wanted.add(entry.getQueueId());
        Object manager=HostPanelFactory.call(HostPanelFactory.get(publisher,"b"),profile.providerMethod());
        var songs=new HashMap<Long,Song>();
        collect((List<?>)HostPanelFactory.call(manager,"n"),metadata,typeReader,wanted,songs);
        if (!wanted.isEmpty() && profile.alternateQueueWindow()) {
            Method alternate=manager.getClass().getMethod("o",int.class);
            alternate.setAccessible(true);
            collect((List<?>)alternate.invoke(manager,0),metadata,typeReader,wanted,songs);
        }
        var items=new ArrayList<QueuePlan.Item>();
        for(var entry:published)items.add(new QueuePlan.Item(entry.getQueueId(),songs.get(entry.getQueueId())));
        runtime.queue(context,session,List.copyOf(items));
    }
    private static void collect(List<?> models, Class<?> metadata, Method typeReader, HashSet<Long> wanted,
                                HashMap<Long, Song> songs) throws ReflectiveOperationException {
        for(Object model:models) {
            if(!metadata.isInstance(model))continue;
            long id=((Number)HostPanelFactory.call(model,"m")).longValue();
            if(wanted.contains(id)) {
                Song song=QueueItemDecoder.read(model,typeReader);
                if(song!=null){songs.put(id,song);wanted.remove(id);}
            }
            if(wanted.isEmpty())break;
        }
    }
}
