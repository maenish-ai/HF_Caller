package com.hfcaller

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface ScreenFrameSource:Closeable {
    val running:Boolean
    fun takeFrame():ByteArray?
}

/** No recording or audio capture. One OS projection, one resizable virtual display. */
internal class ScreenCaptureSource private constructor(private val projection:MediaProjection,
    private val density:Int,private val allowed:()->Boolean):ScreenFrameSource {
    private val lock=Any()
    private val stopped=AtomicBoolean(false)
    private val latest=AtomicReference<ByteArray?>(null)
    private val thread=HandlerThread("hfcaller-screen-capture").apply{start()}
    private val handler=Handler(thread.looper)
    private var reader:ImageReader?=null
    private var display:VirtualDisplay?=null
    private var last=0L
    override val running:Boolean get()=!stopped.get()
    override fun takeFrame():ByteArray?=latest.getAndSet(null)
    private val callback=object:MediaProjection.Callback(){
        override fun onStop(){close()}
        override fun onCapturedContentResize(width:Int,height:Int){
            if(width<=0 || height<=0){close();return}
            resize(width,height)
        }
    }

    private fun createReader(width:Int,height:Int):ImageReader =
        ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2).also{source->
            source.setOnImageAvailableListener({available->
                val image=runCatching{available.acquireLatestImage()}.getOrNull()?:return@setOnImageAvailableListener
                try {
                    if(!running || !runCatching(allowed).getOrDefault(false)){close();return@setOnImageAvailableListener}
                    val now=SystemClock.elapsedRealtime()
                    if(now-last>=350L){
                        last=now
                        val bytes=runCatching{encode(image)}.getOrNull()
                        if(bytes!=null){
                            val permitted=runCatching(allowed).getOrDefault(false)
                            synchronized(lock){
                                if(permitted && running && reader===available)latest.getAndSet(bytes)?.fill(0)
                                else bytes.fill(0)
                            }
                        }
                    }
                }finally{runCatching{image.close()}}
            },handler)
        }

    private fun start(width:Int,height:Int)=synchronized(lock){
        require(running && allowed())
        val (w,h)=scaled(width,height)
        projection.registerCallback(callback,handler)
        val source=createReader(w,h)
        reader=source
        display=requireNotNull(projection.createVirtualDisplay("HF_Caller screen share",w,h,density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,source.surface,null,handler))
    }

    /** Android 14+ single-use token: resize the existing virtual display, never create a second one. */
    private fun resize(width:Int,height:Int){
        try{
            synchronized(lock){
                if(!running)return
                val target=display?:return
                val (w,h)=scaled(width,height)
                if(reader?.width==w && reader?.height==h)return
                val previous=reader
                val next=createReader(w,h)
                try{
                    target.resize(w,h,density)
                    target.surface=next.surface
                    reader=next
                    latest.getAndSet(null)?.fill(0)
                    previous?.close()
                }catch(failure:Exception){next.close();throw failure}
            }
        }catch(_:Exception){close()}
    }

    override fun close(){
        if(!stopped.compareAndSet(false,true))return
        synchronized(lock){
            latest.getAndSet(null)?.fill(0)
            runCatching{display?.release()};display=null
            runCatching{reader?.close()};reader=null
            runCatching{projection.unregisterCallback(callback)}
            runCatching{projection.stop()}
            thread.quitSafely()
        }
    }

    companion object {
        private fun scaled(width:Int,height:Int):Pair<Int,Int>{
            require(width>0 && height>0)
            val factor=minOf(1.0,ScreenShareProtocol.MAX_SIDE.toDouble()/maxOf(width,height))
            return (width*factor).toInt().coerceAtLeast(1) to (height*factor).toInt().coerceAtLeast(1)
        }
        fun open(context:Context,data:Intent,allowed:()->Boolean):ScreenCaptureSource {
            require(allowed())
            val manager=requireNotNull(context.getSystemService(MediaProjectionManager::class.java))
            val projection=requireNotNull(manager.getMediaProjection(Activity.RESULT_OK,data))
            val metrics=context.resources.displayMetrics
            val bounds=if(Build.VERSION.SDK_INT>=30)context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds else null
            val source=try{ScreenCaptureSource(projection,metrics.densityDpi.coerceAtLeast(1),allowed)}
            catch(failure:Exception){projection.stop();throw failure}
            return try{source.start(bounds?.width()?:metrics.widthPixels,bounds?.height()?:metrics.heightPixels);source}
            catch(failure:Exception){source.close();throw failure}
        }

        fun boundedJpeg(bytes:ByteArray):Boolean {
            if(!ScreenShareProtocol.validJpeg(bytes))return false
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
            return options.outMimeType=="image/jpeg" && ScreenShareProtocol.validDimensions(options.outWidth,options.outHeight)
        }

        private fun encode(image:Image):ByteArray? {
            val w=image.width;val h=image.height
            require(ScreenShareProtocol.validDimensions(w,h) && image.planes.size==1)
            val plane=image.planes.single()
            require(plane.pixelStride==4 && plane.rowStride>=w*4)
            val source=plane.buffer.duplicate()
            val base=source.position().toLong()
            require(base+(h-1L)*plane.rowStride+w*4L<=source.limit())
            val pixels=ByteBuffer.allocate(w*h*4)
            val row=ByteArray(w*4)
            val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            try{
                for(y in 0 until h){
                    source.position((base+y.toLong()*plane.rowStride).toInt())
                    source.get(row);pixels.put(row)
                }
                pixels.flip();bitmap.copyPixelsFromBuffer(pixels)
                val output=ByteArrayOutputStream()
                if(!bitmap.compress(Bitmap.CompressFormat.JPEG,55,output))return null
                if(output.size()>ScreenShareProtocol.MAX_JPEG){
                    output.reset()
                    if(!bitmap.compress(Bitmap.CompressFormat.JPEG,30,output))return null
                }
                return if(output.size()<=ScreenShareProtocol.MAX_JPEG)output.toByteArray()else null
            }finally{row.fill(0);pixels.array().fill(0);bitmap.recycle()}
        }
    }
}
