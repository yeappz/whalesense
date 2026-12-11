# WhaleSense EchoNet 0.22

Experimental active-sonar echo candidate for WhaleSense. Download the ONNX weights from [Hugging Face](https://huggingface.co/yeapps/WhaleSense-EchoNet/tree/main/echonet022).

The model accepts float32 `env` of shape [1, 1, 781] and outputs per-bin `prob` at the same shape. Inputs require leakage-template subtraction before normalization. See contract.json for the preprocessing formula and threshold.

The supplied report measures 99.39% nominal and 99.34% hard within 10 cm on simulated positive frames. Measured evaluation is marked NOT_PROVIDED. Device accuracy and deployment readiness remain unverified.

ONNX SHA256: 14720169c32a8a0814112220742aa11ad4b0c5be2736d7a8eb8ba13693255fca
