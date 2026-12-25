// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import java.util.ArrayList;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import java.util.Locale;

/** One independent, video-only RTSP client per visible tile, on the main looper. */
@UnstableApi
final class ServerPlayer {
    interface Status { void update(String text); }
    private final Context context;
    private final Surface surface;
    private final String url;
    private final Status status,stats;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private final BufferingStats buffering=new BufferingStats();
    private final Runnable bufferingNotice=this::showBufferingNotice;
    private boolean stopped,retryPending,firstFrame,preferSoftware;
    private int decoderFailures;
    private long attemptStart,lastFrame,reportAt;
    private int failures,reconnects,frames,width,height;
    private final Runnable reconnectTask=()->{retryPending=false;if(!stopped)connect();};
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            if(stopped)return;
            long now=SystemClock.elapsedRealtime();
            if(player!=null&&!retryPending){
                if(!firstFrame && now-attemptStart>20_000)retry("No video from server");
                else if(firstFrame && now-lastFrame>8_000)retry("Video stalled");
                else if(firstFrame && now-attemptStart>30_000)failures=0;
            }
            if(now-reportAt>=2_000){
                double fps=frames*1000.0/(now-reportAt);
                stats.update(String.format(Locale.US,"Server · RTSP/TCP\n%s · %.1f view fps\n%d reconnects · %d decoder failures\nBuffer: %d events · %.1fs total\n%s",
                    width>0?width+"×"+height:"Waiting for video",fps,reconnects,decoderFailures,buffering.events(),buffering.totalMs(now)/1000.0,
                    retryPending?"Reconnecting":!firstFrame?"Starting":buffering.active()?String.format(Locale.US,"Buffering %.1fs",buffering.currentMs(now)/1000.0):"Playing"));
                frames=0;reportAt=now;
            }
            handler.postDelayed(this,1000);
        }
    };
    ServerPlayer(Context context,Surface surface,String url,Status status,Status stats){
        this.context=context;this.surface=surface;this.url=url;this.status=status;this.stats=stats;
    }
    void start(){
        reportAt=SystemClock.elapsedRealtime();
        connect();
        handler.postDelayed(watchdog,1000);
    }
    private void connect(){
        if(stopped||!surface.isValid())return;
        releasePlayer();
        firstFrame=false;frames=0;width=height=0;
        attemptStart=lastFrame=SystemClock.elapsedRealtime();
        status.update("Connecting to server…");
        try{
            DefaultLoadControl control=new DefaultLoadControl.Builder()
                .setBufferDurationsMs(300,1000,100,200)
                .setPrioritizeTimeOverSizeThresholds(true)
                .setTargetBufferBytes(4*1024*1024).build();
            DefaultRenderersFactory renderers=new DefaultRenderersFactory(context).setEnableDecoderFallback(true);
            if(preferSoftware)renderers.setMediaCodecSelector((mime,secure,tunneling)->{
                ArrayList<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> codecs=
                    new ArrayList<>(MediaCodecSelector.DEFAULT.getDecoderInfos(mime,secure,tunneling));
                if(mime.startsWith("video/"))codecs.sort((a,b)->Boolean.compare(b.softwareOnly,a.softwareOnly));
                return codecs;
            });
            ExoPlayer next=new ExoPlayer.Builder(context,renderers).setLoadControl(control).build();
            player=next;
            next.setTrackSelectionParameters(next.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build());
            next.setVideoSurface(surface);
            next.addListener(new Player.Listener(){
                @Override public void onPlaybackStateChanged(int state){
                    if(stopped||retryPending||player!=next)return;
                    if(state==Player.STATE_ENDED)retry("Server stream ended");
                    else if(state==Player.STATE_BUFFERING){
                        if(firstFrame)beginBuffering();
                        else status.update("Waiting for first frame…");
                    } else {
                        endBuffering();
                        if(state==Player.STATE_READY&&firstFrame)status.update("");
                    }
                }
                @Override public void onPlayerError(PlaybackException error){
                    if(stopped||player!=next)return;
                    if(error.errorCode==PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                        error.errorCode==PlaybackException.ERROR_CODE_DECODING_FAILED){
                        decoderFailures++;preferSoftware=true;
                        retry("Decoder recovery (software preferred)");
                    }else retry("Server playback error ("+error.getErrorCodeName()+")");
                }
                @Override public void onRenderedFirstFrame(){
                    if(stopped||retryPending||player!=next)return;
                    if(!firstFrame){
                        firstFrame=true;lastFrame=SystemClock.elapsedRealtime();status.update("");
                        if(next.getPlaybackState()==Player.STATE_BUFFERING)beginBuffering();
                    }
                }
                @Override public void onVideoSizeChanged(VideoSize size){
                    if(stopped||player!=next)return;
                    width=size.width;height=size.height;
                }
            });
            next.setMediaSource(new RtspMediaSource.Factory().setForceUseRtpTcp(true)
                .setTimeoutMs(8_000).createMediaSource(MediaItem.fromUri(url)));
            next.prepare();next.play();
        }catch(RuntimeException e){retry("Could not open server stream");}
    }
    private void beginBuffering(){
        if(buffering.begin(SystemClock.elapsedRealtime())){
            handler.removeCallbacks(bufferingNotice);
            handler.postDelayed(bufferingNotice,BufferingStats.NOTICE_MS);
        }
    }
    private void showBufferingNotice(){
        if(!stopped&&!retryPending&&player!=null&&firstFrame
            &&player.getPlaybackState()==Player.STATE_BUFFERING
            &&buffering.shouldShow(SystemClock.elapsedRealtime())) status.update("Buffering server stream…");
    }
    private void endBuffering(){
        handler.removeCallbacks(bufferingNotice);
        buffering.end(SystemClock.elapsedRealtime());
    }
    void frameDisplayed(){
        if(stopped||retryPending||player==null||!firstFrame)return;
        lastFrame=SystemClock.elapsedRealtime();frames++;
    }
    private void retry(String reason){
        if(stopped||retryPending)return;
        endBuffering();retryPending=true;failures=Math.min(failures+1,5);reconnects++;
        long delay=Math.min(15_000L,1000L<<failures);
        status.update(reason+" · retry in "+delay/1000+"s");
        // Release outside the player callback and cancel if the tile is disposed.
        handler.post(()->{if(!stopped&&retryPending)releasePlayer();});
        handler.postDelayed(reconnectTask,delay);
    }
    private void releasePlayer(){
        endBuffering();
        ExoPlayer old=player;player=null;
        if(old!=null){
            try{old.clearVideoSurface();}catch(RuntimeException ignored){}
            try{old.release();}catch(RuntimeException ignored){}
        }
    }
    void stop(){
        if(stopped)return;
        stopped=true;handler.removeCallbacksAndMessages(null);releasePlayer();surface.release();
    }
}
