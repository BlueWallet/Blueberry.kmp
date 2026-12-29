package io.bluewallet.perseverus

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The host JVM can't load every shipped image, so check each file's format, CPU type and (Android 64-bit) page alignment. */
class PrebuiltLibrariesTest {
    private val machineByAbi = mapOf("arm64-v8a" to 183, "armeabi-v7a" to 40, "x86_64" to 62)

    private fun load(path: String): ByteBuffer = ByteBuffer.wrap(File(path).readBytes()).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun every_android_abi_holds_an_elf_library_for_that_abi() {
        for ((abi, machine) in machineByAbi) {
            val lib = load("prebuilt/jniLibs/$abi/libperseverus_sdk.so")
            assertEquals(ELF_MAGIC, lib.getInt(0), "$abi: not an ELF file")
            assertEquals(machine, lib.getShort(ELF_MACHINE_OFFSET).toInt() and 0xffff, "$abi: wrong ELF machine type")
        }
    }

    @Test
    fun the_64_bit_android_libraries_are_linked_for_16_kb_pages() {
        for (abi in listOf("arm64-v8a", "x86_64")) {
            val lib = load("prebuilt/jniLibs/$abi/libperseverus_sdk.so")
            val phoff = lib.getLong(ELF64_PHOFF).toInt()
            val phentsize = lib.getShort(ELF64_PHENTSIZE).toInt()
            val loads =
                (0 until lib.getShort(ELF64_PHNUM).toInt()).map { phoff + it * phentsize }.filter { lib.getInt(it) == PT_LOAD }
            assertTrue(loads.isNotEmpty(), "$abi: no PT_LOAD segment")
            for (header in loads) assertTrue(lib.getLong(header + PT_ALIGN_OFFSET) >= PAGE_16_KB, "$abi: segment not 16 KB aligned")
        }
    }

    @Test
    fun every_desktop_platform_holds_a_library_of_its_own_format_and_cpu() {
        val base = "src/jvmMain/resources"
        val linux = load("$base/linux-x86-64/libperseverus_sdk.so")
        assertEquals(ELF_MAGIC, linux.getInt(0), "linux-x86-64: not an ELF file")
        assertEquals(ELF_X86_64, linux.getShort(ELF_MACHINE_OFFSET).toInt(), "linux-x86-64: wrong ELF machine type")
        for ((dir, cpu) in mapOf("darwin-aarch64" to MACHO_ARM64, "darwin-x86-64" to MACHO_X86_64)) {
            val lib = load("$base/$dir/libperseverus_sdk.dylib")
            assertEquals(MACHO_64_MAGIC, lib.getInt(0), "$dir: not a 64-bit Mach-O file")
            assertEquals(cpu, lib.getInt(MACHO_CPU_OFFSET), "$dir: wrong Mach-O CPU type")
        }
        val dll = load("$base/win32-x86-64/perseverus_sdk.dll")
        assertEquals(MZ_MAGIC, dll.getShort(0).toInt() and 0xffff, "win32-x86-64: not a PE file")
        val pe = dll.getInt(PE_POINTER_OFFSET)
        assertEquals(PE_MAGIC, dll.getInt(pe), "win32-x86-64: no PE header")
        assertEquals(PE_X86_64, dll.getShort(pe + PE_MACHINE_OFFSET).toInt() and 0xffff, "win32-x86-64: wrong PE machine type")
    }

    @Test
    fun every_ios_target_holds_a_static_archive() {
        val magic = "!<arch>\n".encodeToByteArray()
        for (dir in listOf("ios-arm64", "ios-simulator-arm64")) {
            val file = File("prebuilt/kmp/ios/$dir/libperseverus_sdk.a")
            assertTrue(file.isFile && file.length() > magic.size, "$dir: missing static archive")
            val header = ByteArray(magic.size)
            file.inputStream().use { it.read(header) }
            assertTrue(header.contentEquals(magic), "$dir: not a Unix ar static archive")
        }
    }

    private companion object {
        const val ELF_MAGIC = 0x464c457f
        const val ELF_MACHINE_OFFSET = 18
        const val ELF_X86_64 = 62
        const val ELF64_PHOFF = 32
        const val ELF64_PHENTSIZE = 54
        const val ELF64_PHNUM = 56
        const val PT_LOAD = 1
        const val PT_ALIGN_OFFSET = 48
        const val PAGE_16_KB = 0x4000L
        const val MACHO_64_MAGIC = 0xfeedfacf.toInt()
        const val MACHO_CPU_OFFSET = 4
        const val MACHO_ARM64 = 0x0100000c
        const val MACHO_X86_64 = 0x01000007
        const val MZ_MAGIC = 0x5a4d
        const val PE_POINTER_OFFSET = 0x3c
        const val PE_MAGIC = 0x00004550
        const val PE_MACHINE_OFFSET = 4
        const val PE_X86_64 = 0x8664
    }
}
