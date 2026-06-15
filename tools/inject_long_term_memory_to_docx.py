import os
import re
import shutil
import tempfile
import zipfile


def _wp_style28_indent1320(text: str) -> str:
    text = (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    )
    return (
        "<w:p>"
        "<w:pPr><w:pStyle w:val='28'/><w:ind w:left='1320'/></w:pPr>"
        "<w:r><w:rPr><w:rFonts w:hint='eastAsia'/></w:rPr>"
        f"<w:t>{text}</w:t>"
        "</w:r>"
        "</w:p>"
    )


def inject_long_term_memory(docx_path: str) -> None:
    if not os.path.exists(docx_path):
        raise FileNotFoundError(docx_path)

    backup_path = docx_path + ".bak"
    if not os.path.exists(backup_path):
        shutil.copy2(docx_path, backup_path)

    with zipfile.ZipFile(docx_path, "r") as z:
        files = z.namelist()
        data = {name: z.read(name) for name in files}

    xml = data["word/document.xml"].decode("utf-8", "ignore")

    insert = "".join(
        [
            _wp_style28_indent1320(
                "长期记忆机制：基于用户ID/设备ID沉淀关键风险事件，解决长线诱导型诈骗的跨会话识别与溯源。"
            ),
            _wp_style28_indent1320(
                "存储分层：Redis保存30分钟会话上下文（对话历史/最近风险等级等），MySQL表long_term_memory_record持久化长期记忆条目。"
            ),
            _wp_style28_indent1320(
                "记忆结构：event_type（事件类型）+ summary（摘要）+ impact_score（影响权重）+ event_timestamp（时间），便于检索与加权评分。"
            ),
            _wp_style28_indent1320(
                "注入与更新：会话绑定用户时预加载最近50条长期记忆；每次研判后生成记忆条目写入MySQL并用于后续综合风险分计算。"
            ),
            _wp_style28_indent1320(
                "保留与安全：默认保留90天（可配置），仅摘要化存储避免敏感信息过量落库，支持个性化阈值与画像更新。"
            ),
        ]
    )

    # 在“项目亮点”处：列表项“用户长期记忆”后面原本留了若干个空白缩进段落（style=28, indent=1320）。
    # 我们用同样的样式替换这些空白段落，保持文档风格一致。
    q = r"['\"]"
    style28 = rf"<w:pStyle\s+w:val={q}28{q}\s*/>"
    ind1320 = rf"<w:ind\s+w:left={q}1320{q}\s*/>"

    # 兼容：引号类型不同；“用户长期记忆”可能在多个 w:t 中拆分，但至少会出现一次关键字
    pattern = re.compile(
        rf"("
        rf"<w:p[^>]*>\s*<w:pPr>.*?{style28}.*?<w:numPr>.*?</w:numPr>.*?</w:pPr>.*?"
        rf"(?:<w:t[^>]*>.*?</w:t>.*?)*用户长期记忆.*?</w:p>"
        rf")"
        rf"("
        rf"(?:\s*<w:p[^>]*>\s*<w:pPr>.*?{style28}.*?{ind1320}.*?</w:pPr>\s*</w:p>)+"
        rf")",
        re.S,
    )

    m = pattern.search(xml)
    if not m:
        raise RuntimeError("未在 document.xml 中找到“用户长期记忆”的插入点（pattern mismatch）。")

    new_block = m.group(1) + insert
    xml2 = xml[: m.start()] + new_block + xml[m.end() :]
    data["word/document.xml"] = xml2.encode("utf-8")

    fd, tmp_path = tempfile.mkstemp(suffix=".docx")
    os.close(fd)
    try:
        with zipfile.ZipFile(tmp_path, "w", compression=zipfile.ZIP_DEFLATED) as z:
            for name in files:
                z.writestr(name, data[name])
        try:
            shutil.move(tmp_path, docx_path)
        except PermissionError:
            # 目标文件被占用（例如 Word 正在打开），则写出旁路文件避免覆盖失败
            base, ext = os.path.splitext(docx_path)
            alt = f"{base}_已写入长期记忆{ext or '.docx'}"
            shutil.copy2(tmp_path, alt)
            # 保留 tmp_path 由 finally 清理
            print(f"目标文件被占用，已生成新文件：{alt}")
    finally:
        if os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass


if __name__ == "__main__":
    inject_long_term_memory(r"e:\ATF详细方案.docx")

