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
    private val onDeviceStatusChanged: (String) -> Unit,
    private val onNoteVisual: (note: Int, velocity: Int, isOn: Boolean) -> Unit,
    private val onSustainChanged: (rawDown: Boolean) -> Unit
) {
    private val midiManager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class OpenConnection(
        val device: MidiDevice,
        val ports: List<MidiOutputPort>,
        val name: String
    )

    private val connections = mutableMapOf<Int, OpenConnection>()

    private inner class PortReceiver : MidiReceiver() {
        private var runningStatus = 0
        private var inSysEx = false
        private var dataByte0 = -1

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            val end = offset + count
            var i = offset
            while (i < end) {
                val b = msg[i].toInt() and 0xFF
                i++

                // System Real-Time messages (0xF8..0xFF) can appear anywhere without affecting running status
                if (b >= 0xF8) continue

                if (b == 0xF0) {
                    inSysEx = true
                    runningStatus = 0
                    dataByte0 = -1
                    continue
                }
                if (b == 0xF7) {
                    inSysEx = false
                    continue
                }
                if (inSysEx) {
                    if ((b and 0x80) != 0) {
                        inSysEx = false // Aborted SysEx by new status byte
                    } else {
                        continue
                    }
                }

                if ((b and 0x80) != 0) {
                    // New status byte
                    if (b >= 0xF0) {
                        runningStatus = 0
                        dataByte0 = -1
                    } else {
                        runningStatus = b
                        dataByte0 = -1
                    }
                    continue
                }

                // Data byte (0x00..0x7F)
                if (runningStatus == 0) continue

                val type = runningStatus and 0xF0
                // Program Change (0xC0) and Channel Pressure (0xD0) are 1-data-byte messages
                if (type == 0xC0 || type == 0xD0) {
                    dataByte0 = -1
                    continue
                }

                if (dataByte0 < 0) {
                    dataByte0 = b
                } else {
                    val d1 = dataByte0
                    val d2 = b
                    dataByte0 = -1

                    // Push immediately to native audio engine on MIDI binder thread (zero delay)
                    AudioEngine.nativePushMidi(runningStatus, d1, d2)

                    when (type) {
                        0x90 -> {
                            val isOn = d2 > 0
                            mainHandler.post { onNoteVisual(d1, d2, isOn) }
                        }
                        0x80 -> {
                            mainHandler.post { onNoteVisual(d1, 0, false) }
                        }
                        0xB0 -> {
                            if (d1 == 64) {
                                val down = d2 >= 64
                                mainHandler.post { onSustainChanged(down) }
                            }
                        }
                    }
                }
            }
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            openDeviceIfNeeded(device)
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            closeDevice(device.id)
            updateStatusText()
        }
    }

    @Suppress("DEPRECATION")
    fun start() {
        val mgr = midiManager ?: run {
            onDeviceStatusChanged("MIDI not supported")
            return
        }
        mgr.registerDeviceCallback(deviceCallback, mainHandler)
        for (info in mgr.devices) {
            openDeviceIfNeeded(info)
        }
        updateStatusText()
    }

    fun stop() {
        midiManager?.unregisterDeviceCallback(deviceCallback)
        val ids = connections.keys.toList()
        for (id in ids) {
            closeDevice(id)
        }
    }

    private fun openDeviceIfNeeded(info: MidiDeviceInfo) {
        if (info.outputPortCount <= 0 || connections.containsKey(info.id)) return
        val mgr = midiManager ?: return

        mgr.openDevice(info, { device ->
            if (device == null) return@openDevice
            val openedPorts = mutableListOf<MidiOutputPort>()
            for (p in 0 until info.outputPortCount) {
                val port = device.openOutputPort(p)
                if (port != null) {
                    port.connect(PortReceiver())
                    openedPorts.add(port)
                }
            }
            if (openedPorts.isEmpty()) {
                try { device.close() } catch (_: Exception) {}
                return@openDevice
            }
            val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
                ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
                ?: "USB MIDI Keyboard"
            connections[info.id] = OpenConnection(device, openedPorts, name)
            updateStatusText()
        }, mainHandler)
    }

    private fun closeDevice(id: Int) {
        val conn = connections.remove(id) ?: return
        for (p in conn.ports) {
            try { p.close() } catch (_: Exception) {}
        }
        try { conn.device.close() } catch (_: Exception) {}
    }

    private fun updateStatusText() {
        val text = if (connections.isEmpty()) {
            "USB MIDI: Waiting..."
        } else {
            "USB MIDI: " + connections.values.joinToString(", ") { it.name }
        }
        mainHandler.post { onDeviceStatusChanged(text) }
    }
}
