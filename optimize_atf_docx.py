# -*- coding: utf-8 -*-
"""Optimize e:\\ATF详细方案.docx -> e:\\ATF详细方案_优化版.docx"""
from __future__ import annotations

import shutil
import sys
from pathlib import Path

from docx import Document
from docx.oxml import OxmlElement
from docx.text.paragraph import Paragraph


def insert_paragraph_after(paragraph: Paragraph, text: str = "") -> Paragraph:
    new_p = OxmlElement("w:p")
    paragraph._element.addnext(new_p)
    new_para = Paragraph(new_p, paragraph._parent)
    if text:
        new_para.add_run(text)
    return new_para


def main() -> int:
    src = Path(r"e:\ATF详细方案.docx")
    out = Path(r"e:\ATF详细方案_优化版.docx")
    if not src.exists():
        print("missing", src)
        return 1
    shutil.copy2(src, out)
    d = Document(str(out))

    subs = [
        ("支持至少3中模态", "支持至少3种模态"),
        ("transformrers", "Transformers（Hugging Face）"),
        ("传统反计手段", "传统反诈手段"),
        ("项目组长定期最终项目计划", "项目组长定期跟踪项目计划"),
    ]
    for p in d.paragraphs:
        t = p.text
        if not t:
            continue
        nt = t
        for a, b in subs:
            if a in nt:
                nt = nt.replace(a, b)
        nt = nt.rstrip()
        if nt != t:
            p.text = nt

    # merge 测试阶段 broken line
    for i, p in enumerate(d.paragraphs):
        tx = p.text.strip()
        if "测试、运行阶段" in tx and tx.endswith("测试阶段"):
            if i + 1 < len(d.paragraphs):
                nxt = d.paragraphs[i + 1]
                n2 = nxt.text.strip()
                if n2 in ("确保安全、可信、精确。", "确保安全、可信、精确"):
                    p.text = p.text.rstrip() + n2
                    nxt.text = ""
            break

    # 2.1.1 / 2.1.2 before 用户层目标
    for p in d.paragraphs:
        if p.text.strip() == "用户层目标":
            p.insert_paragraph_before(
                "围绕里程碑与交付物，建立例会、周报与看板机制，对需求变更、接口依赖与演示风险进行跟踪；关键节点组织复盘，确保前后端与算法协同节奏可控。"
            )
            p.insert_paragraph_before("2.1.2 管理层目标")
            p.insert_paragraph_before(
                "响应全民反诈与智能化风控方向，形成可演示、可迭代、可扩展的多模态反诈技术方案与工程化交付物，为赛题展示及后续成果转化预留接口与文档基础。"
            )
            p.insert_paragraph_before("2.1.1 战略层目标")
            break

    # 3.1 before 功能说明 (exact heading)
    for p in d.paragraphs:
        if p.text.strip() == "功能说明":
            p.insert_paragraph_before(
                "结合赛题与命题材料，梳理多模态输入、风险分级、监护人联动、RAG 更新等必选能力；通过竞品与同类产品调研明确差异化点；将结论转化为功能优先级与验收口径，为概要设计与迭代排期提供依据。"
            )
            p.insert_paragraph_before("3.1 需求调研")
            break

    # 5.2 + 5.2.1 + 5.2.2 before old 项目计划跟踪
    # insert_paragraph_before：代码中**先**写的那次 insert 最终在整段**最上方**，**最后**一次 insert 紧贴锚点段落之上
    for p in d.paragraphs:
        t = p.text.strip()
        if t.startswith("5.2.2") and "项目计划跟踪" in t:
            p.insert_paragraph_before("5.2 项目监控")
            p.insert_paragraph_before("5.2.1 项目评审")
            p.insert_paragraph_before(
                "在立项、概要设计、联调完成与演示冻结等节点组织评审，对多模态时延、接口稳定性与交付物一致性进行确认，记录问题清单与整改结论。"
            )
            p.insert_paragraph_before("5.2.2 任务分解与进度安排")
            p.insert_paragraph_before(
                "采用工作分解结构（WBS）将任务分解为前端、后端、算法与文档测试等线路，明确责任人、工期与依赖关系；结合例会周报跟踪关键路径，对高风险任务预留缓冲。"
            )
            if p.text.strip().startswith("5.2.2"):
                p.text = p.text.replace("5.2.2", "5.2.3", 1)
            break

    for p in d.paragraphs:
        t = p.text.strip()
        if t.startswith("5.2.3 偏差控制"):
            p.text = p.text.replace("5.2.3", "5.2.4", 1)
        elif t.startswith("5.2.4 项目进展汇报"):
            p.text = p.text.replace("5.2.4", "5.2.5", 1)
        elif t.startswith("5.2.5 项目沟通管理"):
            p.text = p.text.replace("5.2.5", "5.2.6", 1)

    # 5.2.7、5.2.8 与 5.3 总述插入在 5.3.1 之前（先写标题与总述，最后写最贴近 5.3.1 的风险正文）
    for p in d.paragraphs:
        if p.text.strip().startswith("5.3.1"):
            p.insert_paragraph_before("5.3 工作总量")
            p.insert_paragraph_before(
                "从需求、研发、测试到交付物整理进行工作量统计与里程碑对齐，便于过程管理与答辩材料准备。"
            )
            p.insert_paragraph_before("5.2.7 项目质量管理")
            p.insert_paragraph_before(
                "在编码规范、接口联调与提测环节实行自检与交叉检查；对核心反诈链路安排回归测试用例，确保主要演示路径稳定可复现。"
            )
            p.insert_paragraph_before("5.2.8 项目风险管理")
            p.insert_paragraph_before(
                "识别进度、质量、演示与外部环境等风险，制定应对预案；对长耗时推理、弱网与第三方服务不可用等场景保留降级策略与沟通机制。"
            )
            break

    # 5.3.1 工作范围：补（1）并顺延
    for p in d.paragraphs:
        if p.text.strip().startswith("（2）项目可行性分析"):
            p.text = "（1）需求调研、赛题分析与范围界定；"
            break
    for p in d.paragraphs:
        if p.text.strip().startswith("（3）产品与技术研发"):
            p.text = "（2）项目可行性分析；"
            break
    for p in d.paragraphs:
        if p.text.strip().startswith("（4）项目设计与管理"):
            p.text = "（3）产品与技术研发；"
            break

    # 在（3）后插入（4）
    anchor = None
    for p in d.paragraphs:
        if p.text.strip() == "（3）产品与技术研发；":
            anchor = p
            break
    if anchor:
        insert_paragraph_after(anchor, "（4）项目设计与管理、测试验证与交付物整理；")

    d.save(str(out))
    print("written", out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
