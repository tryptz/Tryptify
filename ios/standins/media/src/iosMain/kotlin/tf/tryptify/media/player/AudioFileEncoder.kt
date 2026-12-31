package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.AudioToolbox.AudioConverterRefVar
import platform.AudioToolbox.AudioConverterSetProperty
import platform.AudioToolbox.ExtAudioFileCreateWithURL
import platform.AudioToolbox.ExtAudioFileDispose
import platform.AudioToolbox.ExtAudioFileGetProperty
import platform.AudioToolbox.ExtAudioFileRef
import platform.AudioToolbox.ExtAudioFileRefVar
import platform.AudioToolbox.ExtAudioFileSetProperty
import platform.AudioToolbox.ExtAudioFileWrite
import platform.AudioToolbox.kAudioConverterEncodeBitRate
import platform.AudioToolbox.kAudioFileFlags_EraseFile
import platform.AudioToolbox.kAudioFileMPEG4Type
import platform.AudioToolbox.kExtAudioFileProperty_AudioConverter
import platform.AudioToolbox.kExtAudioFileProperty_ClientDataFormat
import platform.AudioToolbox.kExtAudioFileProperty_ConverterConfig
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreAudioTypes.kAudioFormatFlagIsPacked
import platform.CoreAudioTypes.kAudioFormatFlagIsSignedInteger
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.CoreAudioTypes.kAudioFormatOpus
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFURLCreateWithFileSystemPath
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFURLPOSIXPathStyle
import platform.Foundation.CFBridgingRetain
import platform.darwin.UInt32Var
import tf.tryptify.jvm.FilePaths
import tf.tryptify.jvm.NativeMemory

/** PCM into an .mp4 of Opus or AAC, by iOS's own encoder. */
internal class AudioFileEncoder(path: String, mimeType: String, val input: AudioProcessor.AudioFormat, bitrate: Int) {

    class EncodeException(message: String) : Exception(message)

    private var file: ExtAudioFileRef? = null
    private val frameSize = input.bytesPerFrame

    init {
        memScoped {
            val opus = when (mimeType) {
                MimeTypes.AUDIO_OPUS -> true
                MimeTypes.AUDIO_AAC -> false
                else -> throw EncodeException("No encoder for $mimeType")
            }
            val target = alloc<AudioStreamBasicDescription>()
            target.mSampleRate = input.sampleRate.toDouble()
            target.mFormatID = if (opus) kAudioFormatOpus else kAudioFormatMPEG4AAC
            target.mChannelsPerFrame = input.channelCount.convert()
            target.mFramesPerPacket = if (opus) (input.sampleRate / 50).convert() else 1024u

            val name = CFBridgingRetain(FilePaths.real(path))
            val url = CFURLCreateWithFileSystemPath(kCFAllocatorDefault, name?.reinterpret(), kCFURLPOSIXPathStyle, false)
            val out = alloc<ExtAudioFileRefVar>()
            val status = ExtAudioFileCreateWithURL(url, kAudioFileMPEG4Type, target.ptr, null, kAudioFileFlags_EraseFile, out.ptr)
            if (url != null) CFRelease(url)
            if (name != null) CFRelease(name)
            if (status != 0) throw EncodeException("iOS makes no such file: $status")
            file = out.value

            val floats = input.encoding == C.ENCODING_PCM_FLOAT
            val source = alloc<AudioStreamBasicDescription>()
            source.mSampleRate = input.sampleRate.toDouble()
            source.mFormatID = kAudioFormatLinearPCM
            source.mFormatFlags = kAudioFormatFlagIsPacked or (if (floats) kAudioFormatFlagIsFloat else kAudioFormatFlagIsSignedInteger)
            source.mBytesPerFrame = frameSize.convert()
            source.mBytesPerPacket = frameSize.convert()
            source.mFramesPerPacket = 1u
            source.mChannelsPerFrame = input.channelCount.convert()
            source.mBitsPerChannel = if (floats) 32u else 16u
            val set = ExtAudioFileSetProperty(
                file, kExtAudioFileProperty_ClientDataFormat, sizeOf<AudioStreamBasicDescription>().convert(), source.ptr,
            )
            if (set != 0) {
                close()
                throw EncodeException("iOS has no encoder for $mimeType from $input: $set")
            }
            if (bitrate > 0) setBitrate(bitrate)
        }
    }

    /** Not every rate is allowed; when this one is not, iOS's own choice stands. */
    private fun setBitrate(bitrate: Int) = memScoped {
        val converter = alloc<AudioConverterRefVar>()
        val size = alloc<UInt32Var>()
        size.value = sizeOf<AudioConverterRefVar>().convert()
        if (ExtAudioFileGetProperty(file, kExtAudioFileProperty_AudioConverter, size.ptr, converter.ptr) != 0) return@memScoped
        val made = converter.value ?: return@memScoped
        val rate = alloc<UInt32Var>()
        rate.value = bitrate.convert()
        AudioConverterSetProperty(made, kAudioConverterEncodeBitRate, sizeOf<UInt32Var>().convert(), rate.ptr)
        // The file reads the converter's settings again only when told that they changed.
        val none = alloc<kotlinx.cinterop.COpaquePointerVar>()
        none.value = null
        ExtAudioFileSetProperty(file, kExtAudioFileProperty_ConverterConfig, sizeOf<kotlinx.cinterop.COpaquePointerVar>().convert(), none.ptr)
    }

    /** All of [buffer], which must be direct. */
    fun write(buffer: ByteBuffer) = memScoped {
        val frames = buffer.remaining() / frameSize
        if (frames <= 0) {
            buffer.position(buffer.limit())
            return@memScoped
        }
        val base = (buffer as NativeMemory).nativeAddress!!.reinterpret<kotlinx.cinterop.ByteVar>()
        val list = alloc<AudioBufferList>()
        list.mNumberBuffers = 1u
        val first = list.mBuffers[0]
        first.mNumberChannels = input.channelCount.convert()
        first.mDataByteSize = (frames * frameSize).convert()
        first.mData = kotlinx.cinterop.interpretCPointer(base.rawValue + buffer.position().toLong())
        val status = ExtAudioFileWrite(file, frames.convert(), list.ptr)
        if (status != 0) throw EncodeException("iOS did not encode: $status")
        buffer.position(buffer.limit())
    }

    /** The end of the file is only written now. */
    fun finish() {
        val open = file ?: return
        file = null
        val status = ExtAudioFileDispose(open)
        if (status != 0) throw EncodeException("The file was not finished: $status")
    }

    fun close() {
        file?.let { ExtAudioFileDispose(it) }
        file = null
    }
}
