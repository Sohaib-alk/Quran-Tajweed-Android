"""The bundled model: HisnLabs tajweed-v2 onnx/model-fp32.onnx, dynamically quantized here with int8 MatMul only.
The published model-int8.onnx also quantizes the two input convolutions (ConvInteger), which onnxruntime-android 1.20
cannot run. Measured on the same tests, this one is as accurate (synth2.py)."""
from onnxruntime.quantization import quantize_dynamic, QuantType
quantize_dynamic('../tw2/onnx/model-fp32.onnx', '../tw2/onnx/model-int8-mm.onnx', op_types_to_quantize=['MatMul', 'Gemm'],
                 weight_type=QuantType.QInt8)
