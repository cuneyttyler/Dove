package com.example.androidpiano

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper

class MidiInputManager(
    context: Context,
    private val onDeviceChanged: (String) -> Unit,
    private val onNoteVisual: (note: Int, isOn: Boolean) -> Unit,
    private val onMidiEvent: ((status: Int, data1: Int, data2: Int) -> Unit)? = null
) {
    private val midiManager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeDevice: MidiDevice? = null
    private var activePort: MidiOutputPort? = null

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            var i = offset
            val end = offset + count
            while (i < end) {
                val status = msg[i].toInt() and 0xFF
                if (status >= 0xF0) {
                    i++
                    continue
                }
                val type = status and 0xF0
                if ((type == 0x90 || type == 0x80 || type == 0xB0) && i + 2 < end) {
                    val data1 = msg[i + 1].toInt() and 0x7F
                    val data2 = msg[i + 2].toInt() and 0x7F
                    if (onMidiEvent != null) {
                        onMidiEvent.invoke(status, data1, data2)
                    } else {
                        AudioEngine.nativePushMidi(status, data1, data2)
                    }

                    if (type == 0x90 && data2 > 0) {
                        mainHandler.post { onNoteVisual(data1, true) }
                    } else if (type == 0x80 || (type == 0x90 && data2 == 0)) {
                        mainHandler.post { onNoteVisual(data1, false) }
                    }
                    i += 3
                } else {
                    i++
                }
            }
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            openFirstAvailableDevice()
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            if (activeDevice?.info?.id == device.id) {
                closeActiveDevice()
                mainHandler.post { onDeviceChanged("No MIDI keyboard connected") }
            }
        }
    }

    fun start() {
        val mgr = midiManager ?: run {
            onDeviceChanged("MIDI not supported on this device")
            return
        }
        mgr.registerDeviceCallback(deviceCallback, mainHandler)
        openFirstAvailableDevice()
    }

    fun stop() {
        midiManager?.unregisterDeviceCallback(deviceCallback)
        closeActiveDevice()
    }

    @Suppress("DEPRECATION")
    private fun openFirstAvailableDevice() {
        val mgr = midiManager ?: return
        val devices = mgr.devices
        for (info in devices) {
            if (info.outputPortCount > 0) {
                mgr.openDevice(info, { device ->
                    if (device != null) {
                        closeActiveDevice()
                        activeDevice = device
                        activePort = device.openOutputPort(0)?.apply {
                            connect(receiver)
                        }
                        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
                            ?: "USB MIDI Keyboard"
                        mainHandler.post { onDeviceChanged("Connected: $name") }
                    }
                }, mainHandler)
                return
            }
        }
        mainHandler.post { onDeviceChanged("Waiting for USB MIDI keyboard...") }
    }

    private fun closeActiveDevice() {
        try {
            activePort?.disconnect(receiver)
            activePort?.close()
            activeDevice?.close()
        } catch (_: Exception) {
        }
        activePort = null
        activeDevice = null
    }
}
