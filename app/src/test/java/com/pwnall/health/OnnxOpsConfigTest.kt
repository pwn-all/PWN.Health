package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/**
 * Every shipped model, held against tools/onnxruntime-android: its operators are in ops.config, the
 * list the phone's ONNX Runtime was built from, and its name is in the README that says what the
 * next config is made from.
 *
 * A kernel that build left out fails on a phone, at session creation, and nowhere else: the JVM
 * tests run the full desktop runtime. This reads the graphs as they are stored. The runtime goes on
 * to fuse some nodes into kernels of its own, which only make_ops_config.py sees, so passing here
 * is necessary and not enough: ShippedModelsTest on a device stays the proof.
 */
class OnnxOpsConfigTest {
    private val tools: File = sequenceOf("../tools", "tools").map(::File).first(File::isDirectory)
        .resolve("onnxruntime-android")
    private val models: List<File> = sequenceOf("src/main/assets", "app/src/main/assets").map(::File)
        .first(File::isDirectory).walk().filter { it.extension == "onnx" }.sortedBy { it.path }.toList()
        .ifEmpty { error("No .onnx where this test looks; fix the path rather than the test.") }

    /** ops.config: the operators built in, by domain and opset. */
    private val built: Map<Pair<String, Long>, Set<String>> = tools.resolve("ops.config").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line ->
            val (domain, opset, operators) = line.split(';')
            (domain to opset.toLong()) to operators.split(',').toSet()
        }

    /**
     * The build keeps a kernel when the config lists its operator at an opset that kernel serves,
     * so an operator listed at the model's own opset is the kernel the model gets. A model at an
     * opset the config has no line for fails here until the config is made again with it.
     */
    @Test
    fun everyOperatorOfEveryModelIsBuiltIn() {
        models.forEach { model ->
            val opsets = mutableMapOf<String, Long>()
            val used = mutableSetOf<Pair<String, String>>()
            ByteBuffer.wrap(model.readBytes()).fields { number, _, bytes ->
                when (number) {
                    MODEL_OPSET_IMPORT -> opsets += bytes.opset()
                    MODEL_GRAPH -> bytes.operators(used)
                }
            }
            assertEquals(
                "${model.name}, at $opsets, uses operators ops.config does not list there",
                emptyList<Pair<String, String>>(),
                used.filter { (domain, operator) -> operator !in built[domain to opsets[domain]].orEmpty() },
            )
        }
    }

    /** A model the README's list leaves out is a model the next config is made without. */
    @Test
    fun theReadmeNamesEveryModel() {
        val readme = tools.resolve("README.md").readText()
        assertEquals(emptyList<String>(), models.map { it.name }.filterNot { it in readme })
    }

    /** An OperatorSetIdProto. */
    private fun ByteBuffer.opset(): Pair<String, Long> {
        var domain = DEFAULT_DOMAIN
        var version = 0L
        fields { field, value, bytes ->
            when (field) {
                OPSET_DOMAIN -> domain = bytes.text().ifEmpty { DEFAULT_DOMAIN }
                OPSET_VERSION -> version = value
            }
        }
        return domain to version
    }

    /** Domain and operator of every node of a GraphProto, and of the graphs If and Loop nodes carry. */
    private fun ByteBuffer.operators(into: MutableSet<Pair<String, String>>) {
        fields { number, _, node ->
            if (number == GRAPH_NODE) {
                var domain = DEFAULT_DOMAIN
                var operator = ""
                node.fields { field, _, bytes ->
                    when (field) {
                        NODE_OP_TYPE -> operator = bytes.text()

                        NODE_DOMAIN -> domain = bytes.text().ifEmpty { DEFAULT_DOMAIN }

                        NODE_ATTRIBUTE -> bytes.fields { attribute, _, graph ->
                            if (attribute == ATTRIBUTE_GRAPH || attribute == ATTRIBUTE_GRAPHS) graph.operators(into)
                        }
                    }
                }
                into += domain to operator
            }
        }
    }

    /**
     * The fields of the protobuf message this buffer holds: [visit] gets a varint's value, or the
     * bytes of a length-delimited field. The weights are skipped where they lie, not copied.
     */
    private fun ByteBuffer.fields(visit: (number: Int, value: Long, bytes: ByteBuffer) -> Unit) {
        while (hasRemaining()) {
            val tag = varint()
            val number = (tag ushr TAG_TYPE_BITS).toInt()
            when ((tag and TAG_TYPE_MASK).toInt()) {
                WIRE_VARINT -> visit(number, varint(), ByteBuffer.allocate(0))

                WIRE_FIXED64 -> position(position() + Long.SIZE_BYTES)

                WIRE_FIXED32 -> position(position() + Int.SIZE_BYTES)

                WIRE_BYTES -> {
                    val length = varint().toInt()
                    visit(number, 0, slice().apply { limit(length) })
                    position(position() + length)
                }

                else -> error("Not a protobuf message this test can read")
            }
        }
    }

    private fun ByteBuffer.varint(): Long {
        var value = 0L
        var shift = 0
        do {
            val byte = get().toInt()
            value = value or ((byte and VARINT_PAYLOAD).toLong() shl shift)
            shift += VARINT_PAYLOAD_BITS
        } while (byte and VARINT_MORE != 0)
        return value
    }

    private fun ByteBuffer.text(): String = Charsets.UTF_8.decode(this).toString()

    // Field numbers from onnx.proto, wire types from the protobuf encoding.
    private companion object {
        const val DEFAULT_DOMAIN = "ai.onnx"
        const val MODEL_GRAPH = 7
        const val MODEL_OPSET_IMPORT = 8
        const val OPSET_DOMAIN = 1
        const val OPSET_VERSION = 2
        const val GRAPH_NODE = 1
        const val NODE_OP_TYPE = 4
        const val NODE_ATTRIBUTE = 5
        const val NODE_DOMAIN = 7
        const val ATTRIBUTE_GRAPH = 6
        const val ATTRIBUTE_GRAPHS = 11
        const val TAG_TYPE_BITS = 3
        const val TAG_TYPE_MASK = 7L
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_BYTES = 2
        const val WIRE_FIXED32 = 5
        const val VARINT_PAYLOAD = 0x7F
        const val VARINT_PAYLOAD_BITS = 7
        const val VARINT_MORE = 0x80
    }
}
