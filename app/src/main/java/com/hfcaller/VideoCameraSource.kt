package com.hfcaller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.io.Closeable

/** Low-bandwidth camera source. Starts only inside an explicitly accepted visible video call. */
internal class VideoCameraSource private constructor(
    private val manager:CameraManager,
    private val cameraId:String,
    width:Int,height:Int,
    private val rotation:()->Int,
    private val captureProfile:()->VideoCaptureProfile,
    private val frame:(VideoImage)->Unit,
    private val failed:()->Unit
):Closeable {
    private val lock=Any()
    @Volatile private var closed=false
    private val thread=HandlerThread("hfcaller-video-camera").apply{start()}
    private val handler=Handler(thread.looper)
    private val reader=ImageReader.newInstance(width,height,ImageFormat.YUV_420_888,2)
    private var camera:CameraDevice?=null
    private var session:CameraCaptureSession?=null
    private var lastFrame=0L

    @SuppressLint("MissingPermission")
    private fun start() {
        reader.setOnImageAvailableListener({ source ->
            val image=runCatching{source.acquireLatestImage()}.getOrNull()?:return@setOnImageAvailableListener
            try {
                val now=SystemClock.elapsedRealtime()
                val profile=captureProfile()
                if(!closed && now-lastFrame>=profile.intervalMs) {
                    lastFrame=now
                    val bytes=runCatching{jpeg(image,profile.jpegQuality)}.getOrNull()
                    if(bytes!=null && !closed)frame(VideoImage(bytes,rotation()))
                }
            } finally {image.close()}
        },handler)
        manager.openCamera(cameraId,object:CameraDevice.StateCallback(){
            override fun onOpened(device:CameraDevice) {
                synchronized(lock) {
                    if(closed){device.close();return}
                    camera=device
                    try {
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(listOf(reader.surface),object:CameraCaptureSession.StateCallback(){
                            override fun onConfigured(configured:CameraCaptureSession) {
                                synchronized(lock){
                                    if(closed){configured.close();return}
                                    session=configured
                                    try {
                                        val request=device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply{addTarget(reader.surface)}
                                        configured.setRepeatingRequest(request.build(),null,handler)
                                    } catch(_:Exception){fail()}
                                }
                            }
                            override fun onConfigureFailed(configured:CameraCaptureSession) {
                                configured.close();fail()
                            }
                        },handler)
                    } catch(_:Exception){fail()}
                }
            }
            override fun onDisconnected(device:CameraDevice){device.close();fail()}
            override fun onError(device:CameraDevice,error:Int){device.close();fail()}
        },handler)
    }

    private fun fail() {
        val wasOpen=synchronized(lock){!closed}
        close()
        if(wasOpen)failed()
    }

    override fun close() {
        synchronized(lock){
            if(closed)return
            closed=true
            runCatching{reader.setOnImageAvailableListener(null,null)}
            runCatching{session?.close()};session=null
            runCatching{camera?.close()};camera=null
            runCatching{reader.close()}
            thread.quitSafely()
        }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun open(context:Context,facing:CameraFacing,captureProfile:()->VideoCaptureProfile,frame:(VideoImage)->Unit,failed:()->Unit):VideoCameraSource {
            val manager=requireNotNull(context.getSystemService(CameraManager::class.java))
            val selected=manager.cameraIdList.mapNotNull{id->
                val c=manager.getCameraCharacteristics(id)
                val map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?:return@mapNotNull null
                val size=map.getOutputSizes(ImageFormat.YUV_420_888)?.filter{
                    it.width in 160..640 && it.height in 120..480 && it.width%2==0 && it.height%2==0
                }?.maxByOrNull{it.width*it.height}?:return@mapNotNull null
                Triple(id,c,size)
            }.filter{
                val front=it.second.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT
                front==(facing==CameraFacing.FRONT)
            }.firstOrNull()?:error("No bounded camera format for selected facing")
            val sensor=selected.second.get(CameraCharacteristics.SENSOR_ORIENTATION)?:0
            require(sensor in listOf(0,90,180,270))
            val front=selected.second.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT
            return VideoCameraSource(manager,selected.first,selected.third.width,selected.third.height,
                {CallMediaPolicy.rotation(sensor,displayDegrees(context),front)},captureProfile,frame,failed)
                .also { try{it.start()}catch(failure:Exception){it.close();throw failure} }
        }

        @Suppress("DEPRECATION")
        private fun displayDegrees(context:Context):Int = when(runCatching{
            context.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation
        }.getOrNull()) {
            Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0
        }

        fun defaultFacing(context:Context):CameraFacing = if(runCatching{
            val manager=requireNotNull(context.getSystemService(CameraManager::class.java))
            manager.cameraIdList.any{id->manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT}
        }.getOrDefault(false))CameraFacing.FRONT else CameraFacing.BACK

        private fun jpeg(image:Image,quality:Int):ByteArray? {
            val crop=image.cropRect
            require(CallMediaPolicy.validCrop(image.width,image.height,crop.left,crop.top,crop.right,crop.bottom))
            require(image.planes.size==3)
            val w=crop.width();val h=crop.height()
            val nv21=ByteArray(w*h*3/2)
            val y=image.planes[0];val u=image.planes[1];val v=image.planes[2]
            fun sample(plane:Image.Plane,x:Int,row:Int):Byte {
                val buffer=plane.buffer
                val index=buffer.position()+row*plane.rowStride+x*plane.pixelStride
                require(index in buffer.position() until buffer.limit())
                return buffer.get(index)
            }
            var index=0
            for(row in 0 until h)for(x in 0 until w)nv21[index++]=sample(y,x+crop.left,row+crop.top)
            for(row in 0 until h/2)for(x in 0 until w/2) {
                nv21[index++]=sample(v,x+crop.left/2,row+crop.top/2);nv21[index++]=sample(u,x+crop.left/2,row+crop.top/2)
            }
            val out=ByteArrayOutputStream()
            try {
                val source=YuvImage(nv21,ImageFormat.NV21,w,h,null)
                val bounds=Rect(0,0,w,h)
                if(!source.compressToJpeg(bounds,quality,out))return null
                if(out.size()>VideoCallProtocol.MAX_JPEG && quality>30) {
                    out.reset()
                    if(!source.compressToJpeg(bounds,30,out))return null
                }
                return if(out.size()<=VideoCallProtocol.MAX_JPEG)out.toByteArray()else null
            }finally{nv21.fill(0)}
        }
    }
}
