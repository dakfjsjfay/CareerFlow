-- D.1-B：新增 LOCAL_MOCK 演示岗位（与 /mock-recruitment/job/1 页面内容一致）
-- 执行前提：预检 dup_count=0、job_total=16，已人工批准
INSERT INTO job (
    company, position, city, salary, jd_content,
    source_type, source_name, verification_status, visibility,
    created_by, external_url, recruitment_status
) VALUES (
    '云帆科技（模拟企业）',
    '前端开发工程师（校招）',
    '上海 · 浦东新区',
    '18-28K · 14薪',
    '标签：Vue3 / TypeScript / Vite / Element Plus / 可视化\n福利：五险一金足额缴纳、弹性工作、导师制培养、年度调薪\n\n岗位职责：\n1. 负责公司核心业务系统的前端开发，参与需求评审、方案设计与代码实现；\n2. 与产品、后端、设计协作，持续打磨页面交互细节与性能表现；\n3. 参与前端工程化建设，沉淀可复用组件与规范，提升团队研发效率。\n\n岗位要求：\n1. 熟悉 HTML / CSS / JavaScript，掌握 Vue3 或 React 任一框架；\n2. 理解组件化与状态管理，对交互与视觉还原有要求；\n3. 具备良好的沟通能力与自驱力，能主动推动问题闭环。',
    'DEMO',
    'LOCAL_MOCK 模拟平台',
    'DEMO',
    'PUBLIC',
    NULL,
    'http://localhost:5173/mock-recruitment/job/1',
    'OPEN'
);
SELECT LAST_INSERT_ID() AS new_job_id;