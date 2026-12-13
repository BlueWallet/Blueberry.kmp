package io.bluewallet.perseverus

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The host JVM can't load the Android images, so check that each ABI folder holds a shared library for that ABI. */
class PrebuiltLibrariesTest {
    private val machineByAbi = mapOf("arm64-v8a" to 183, "armeabi-v7a" to 40, "x86_64" to 62)

    @Test
    fun every_android_abi_holds_an_elf_library_for_that_abi() {
        for ((abi, machine) in machineByAbi) {
            val header = File("prebuilt/jniLibs/$abi/libperseverus_sdk.so").readBytes().copyOf(ELF_HEADER_SIZE)
            assertEquals("7f454c46", header.take(4).joinToString("") { "%02x".format(it) }, "$abi: not an ELF file")
            val elfMachine = (header[ELF_MACHINE_OFFSET].toInt() and 0xff) or ((header[ELF_MACHINE_OFFSET + 1].toInt() and 0xff) shl 8)
            assertEquals(machine, elfMachine, "$abi: wrong ELF machine type")
        }
    }

    private companion object {
        const val ELF_HEADER_SIZE = 20
        const val ELF_MACHINE_OFFSET = 18
    }
}
