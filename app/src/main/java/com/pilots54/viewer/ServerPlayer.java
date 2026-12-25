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
    private boolean stopped,retryPending,firstFrame;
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
                stats.update(String.format(Locale.US,"Server · RTSP/TCP\n%s · %.1f view fps\n%d reconnects",
                    width>0?width+"×"+height:"Waiting for video",fps,reconnects));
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
                .setBufferDurationsMs(500,2000,100,250)
                .setPrioritizeTimeOverSizeThresholds(true)
                .setTargetBufferBytes(4*1024*1024).build();
            ExoPlayer next=new ExoPlayer.Builder(context).setLoadControl(control).build();
            player=next;
            next.setTrackSelectionParameters(next.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build());
            next.setVideoSurface(surface);
            next.addListener(new Player.Listener(){
                @Override public void onPlaybackStateChanged(int state){
                    if(stopped||player!=next)return;
                    if(state==Player.STATE_ENDED)retry("Server stream ended");
                    else if(state==Player.STATE_BUFFERING)status.update(firstFrame?"Buffering server stream…":"Waiting for first frame…");
                    else if(state==Player.STATE_READY&&firstFrame)status.update("");
                }
                @Override public void onPlayerError(PlaybackException error){
                    if(!stopped&&player==next)retry("Server playback error ("+error.getErrorCodeName()+")");
                }
                @Override public void onRenderedFirstFrame(){
                    if(stopped||player!=next)return;
                    firstFrame=true;lastFrame=SystemClock.elapsedRealtime();status.update("");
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
    void frameDisplayed(){
        if(stopped||retryPending||player==null||!firstFrame)return;
        lastFrame=SystemClock.elapsedRealtime();frames++;
    }
    private void retry(String reason){
        if(stopped||retryPending)return;
        retryPending=true;failures=Math.min(failures+1,5);reconnects++;
        long delay=Math.min(15_000L,1000L<<failures);
        status.update(reason+" · retry in "+delay/1000+"s");
        // Release outside the player callback and cancel if the tile is disposed.
        handler.post(()->{if(!stopped&&retryPending)releasePlayer();});
        handler.postDelayed(reconnectTask,delay);
    }
    private void releasePlayer(){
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
