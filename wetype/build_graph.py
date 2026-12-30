"""Generate a weightless ONNX graph for the pinned Mandarin voice pack."""
import argparse
import json
import base64
from hashlib import sha256
from pathlib import Path
import struct
import zlib
import onnx
from onnx import TensorProto as Tensor, helper as h


def offsets(model):
    # Fixed layout of the published July 2026 package. No tensor values are exported.
    if sha256(model).hexdigest() != "0674250a848ce3eb91024b3c0a6eda61b91ea45b2c40e4900130995e89cb9033":
        raise ValueError("Unexpected model")
    p = 763753
    result = {}
    while (length := struct.unpack_from("<I", model, p)[0]):
        p += 4
        name = model[p:p + length].decode()
        p += length
        dtype, _, _, _, _, count, _ = struct.unpack_from("<7I", model, p)
        p += 28
        scale = p if count else None
        p += count * 4
        p += 4 + struct.unpack_from("<I", model, p)[0]
        rank = struct.unpack_from("<I", model, p)[0]
        p += 4
        shape = struct.unpack_from(f"<{rank}I", model, p)
        p += rank * 4
        size = struct.unpack_from("<I", model, p)[0]
        p += 4
        if dtype in (6, 11):
            result[name] = (dtype, shape, p, size, scale)
        p += size
    return result


def graph(records):
    nodes, constants = [], []

    def value(name, data_type, dims, *data):
        constants.append(h.make_tensor(name, data_type, dims, data))
        return name

    def external(name, data_type, shape, start, length):
        tensor = Tensor(name=name, data_type=data_type, dims=shape, data_location=Tensor.EXTERNAL)
        for key, v in (("location", "model.xnet"), ("offset", start), ("length", length)):
            tensor.external_data.add(key=key, value=str(v))
        constants.append(tensor)
        return name

    def fp(name):
        dtype, shape, start, size, _ = records[name]
        assert dtype == 11
        return external(name, Tensor.FLOAT, shape, start, size)

    def op(kind, *inputs, **attrs):
        result = f"n{len(nodes)}"
        nodes.append(h.make_node(kind, inputs, [result], **attrs))
        return result

    peak = value("range", Tensor.FLOAT, [], 127.)
    epsilon = value("floor", Tensor.FLOAT, [], 1e-10)
    attention_scale = value("scale", Tensor.FLOAT, [], 0.125)
    heads = value("heads", Tensor.INT64, [3], -1, 8, 64)
    flat = value("flat", Tensor.INT64, [2], -1, 512)

    def quantize(x):
        maximum = op("ReduceMax", op("Abs", x), axes=[1], keepdims=1)
        scale = op("Div", op("Max", maximum, epsilon), peak)
        signed = op("Cast", op("Round", op("Div", x, scale)), to=Tensor.INT8)
        return signed, scale

    def project(activation, name, bias=False):
        x, scale = activation
        key = name + ".weight_quantized_s8"
        dtype, shape, start, size, factor = records[key]
        assert dtype == 6 and shape[2:] == (1,) and factor is not None
        kernel = external(key, Tensor.INT8, shape[:2], start, size)
        coeff = external(name + ".scale", Tensor.FLOAT, [], factor, 4)
        integer = op("MatMulInteger", x, op("Transpose", kernel, perm=[1, 0]))
        y = op("Mul", op("Cast", integer, to=Tensor.FLOAT), op("Mul", coeff, scale))
        return op("Add", y, fp(name + ".bias")) if bias else y

    def norm(x, name):
        return op("LayerNormalization", x, fp(name + ".weight"), fp(name + ".bias"), epsilon=1e-6)

    def conv(x, name, strides, pads):
        return op("Relu", op("Conv", x, fp("frontend." + name + ".weight"), strides=strides, pads=pads))

    features = conv("mel", "conv2d", [1, 1], [2, 2, 2, 2])
    features = conv(features, "conv2d_1", [5, 1], [1, 3, 1, 3])
    features = conv(features, "conv2d_2", [1, 2], [1, 0, 1, 1])
    frame = op("Flatten", op("Transpose", features, perm=[0, 2, 1, 3]), axis=2)
    state = project(quantize(frame), "frontend.linear", True)
    for i in range(40):
        layer = f"layers.{i}."
        attention = layer + "attention."
        source = quantize(norm(state, layer + "prior_norm"))
        def split(part, order):
            y = project(source, attention + part + "_conv")
            return op("Transpose", op("Reshape", y, heads), perm=order)
        q, k, v = split("q", [1, 0, 2]), split("k", [1, 2, 0]), split("v", [1, 0, 2])
        soft = op("Softmax", op("Mul", op("MatMul", q, k), attention_scale), axis=-1)
        context = op("Reshape", op("Transpose", op("MatMul", soft, v), perm=[1, 0, 2]), flat)
        state = op("Add", state, project(quantize(context), attention + "output_transform_conv"))
        feed = layer + "feed_forward."
        y = project(quantize(norm(state, layer + "middle_norm")), feed + "filter_conv", True)
        gelu = op("FastGelu", y, domain="com.microsoft")
        state = op("Add", state, project(quantize(gelu), feed + "output_conv", True))
    logits = project(quantize(state), "output_conv", True)
    tokens = op("ArgMax", logits, axis=1, keepdims=0)
    g = h.make_graph(nodes, "Mandarin CTC", [h.make_tensor_value_info("mel", Tensor.FLOAT, [1, 1, "T", 40])],
                     [h.make_tensor_value_info(tokens, Tensor.INT64, ["steps"])], initializer=constants)
    model = h.make_model(g, ir_version=9, opset_imports=[h.make_opsetid("", 17), h.make_opsetid("com.microsoft", 1)])
    return model.SerializeToString(deterministic=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weights", type=Path, help="Local, authorized copy of the fixed xnet file")
    args = parser.parse_args()
    proto = graph(offsets(args.weights.read_bytes()))
    digest = sha256(proto).hexdigest()
    if digest != "5dc5bbfcc0abc484dd0d435b0b758490723422ce39b9238de0e145e7bdf87e04":
        raise SystemExit("Unexpected ONNX graph, review the operator and library versions")
    target = Path(__file__).with_name("wetype.pocketoscx")
    doc = json.loads(target.read_text(encoding="utf-8"))
    doc["config"]["graph"] = base64.b64encode(zlib.compress(proto, 9)).decode("ascii")
    target.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(digest)
