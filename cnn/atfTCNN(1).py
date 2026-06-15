import json
import jieba
from tensorflow.keras.models import load_model
from tensorflow.keras.preprocessing.text import tokenizer_from_json
from tensorflow.keras.preprocessing.sequence import pad_sequences

# ===================== 固定路径（你的模型位置） =====================
MODEL_PATH = r"D:\model\output\ATF-CG\textcnn_fraud_model.h5"
TOKENIZER_PATH = r"D:\model\output\ATF-CG\tokenizer.json"
MAX_SEQ_LENGTH = 200

# ===================== 加载模型（只加载一次） =====================
print("正在加载模型，请稍候...")
model = load_model(MODEL_PATH)

with open(TOKENIZER_PATH, 'r', encoding='utf-8') as f:
    tokenizer = tokenizer_from_json(json.load(f))

# ===================== 分词 & 预测函数 =====================
def text_cut(text):
    return " ".join(jieba.lcut(str(text)))

def predict(text):
    cut_text = text_cut(text)
    seq = tokenizer.texts_to_sequences([cut_text])
    padded = pad_sequences(seq, maxlen=MAX_SEQ_LENGTH)
    score = model.predict(padded, verbose=0)[0][0]
    
    label = 1 if score > 0.5 else 0
    result = "诈骗文本" if label == 1 else "正常文本"
    
    print("\n======================================")
    print(f"输入句子：{text}")
    print(f"预测结果：{label} → {result}")
    print(f"置信分数：{score:.4f}")
    print("======================================\n")

# ===================== 循环输入判断（无限使用） =====================
print("\n✅ 模型加载完成！请输入句子进行判断（输入 q 退出）\n")
while True:
    user_input = input("请输入需要判断的句子：")
    if user_input.strip().lower() == "q":
        print("退出程序")
        break
    if user_input.strip() == "":
        continue
    predict(user_input)