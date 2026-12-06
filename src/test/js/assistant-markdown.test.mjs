import test from 'node:test';
import assert from 'node:assert/strict';
import {renderMarkdown,renderDocumentCards} from '../../main/resources/static/js/assistant-markdown.js';
class Element {
    constructor(tag,text=''){this.tag=tag;this.children=[];this.textContent=text;this.events={};this.attributes={};}
    append(...nodes){this.children.push(...nodes);}
    prepend(...nodes){this.children.unshift(...nodes);}
    setAttribute(name,value){this.attributes[name]=value;}
    addEventListener(event,handler){this.events[event]=handler;}
    set innerHTML(_){throw new Error('Untrusted HTML must never be rendered');}
}
class SvgElement extends Element {
    get className(){return {baseVal:''};}
    set className(_value){throw new TypeError('SVGElement.className is read-only');}
}
const document={
    createElement:tag=>new Element(tag),
    createElementNS:(_namespace,tag)=>new SvgElement(tag),
    createTextNode:text=>new Element('#text',text)
};
const flatten=element=>[element,...element.children.flatMap(flatten)];
test('script, HTML, images and javascript links stay text',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'<script>alert(1)</script>\n<img src=x onerror=alert(1)>\n[click](javascript:alert(1))\n[escape](/\\evil.test)\n![img](https://evil.test)',new Set(),()=>{});
    assert.ok(flatten(root).every(e=>['div','p','#text'].includes(e.tag)));
    assert.ok(flatten(root).some(e=>e.textContent.includes('<script>')));
});
test('only issued source numbers get interactive buttons',()=>{
    const root=new Element('div');let clicked;
    renderMarkdown(document,root,'Nguồn [1], bịa [99].',new Set([1]),n=>clicked=n);
    const buttons=flatten(root).filter(e=>e.tag==='button');
    assert.equal(buttons.length,1);
    assert.equal(buttons[0].className,'citation assistant-citation');
    buttons[0].events.click();assert.equal(clicked,1);
});
test('validated research links show meaningful labels while retaining internal source IDs',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'Sách [W7](https://publisher.example/book)[W8](https://school.example/course) và [D2](/view/42).');
    const links=flatten(root).filter(e=>e.tag==='a');
    assert.deepEqual(links.map(e=>e.attributes['data-research-source-id']),['W7','W8','D2']);
    assert.ok(links.every(e=>e.textContent.startsWith('Nguồn: ')));
    assert.ok(links.every(e=>!/^W\d+$/.test(e.textContent)));
    assert.equal(links[2].attributes.href,'/view/42');
});
test('paragraphs, lists, tables and code are preserved safely',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'**Tiêu đề**\n- mục một\n- mục hai\n| A | B |\n| --- | --- |\n| 1 | 2 |\n~~~java\n<script>literal</script>\n~~~',new Set(),()=>{});
    const tags=flatten(root).map(e=>e.tag);
    for(const tag of ['strong','ul','li','table','th','td','pre','code']) assert.ok(tags.includes(tag),tag);
    assert.ok(flatten(root).some(e=>e.tag==='code' && e.textContent==='<script>literal</script>'));
});
test('checklists render safe interactive progress',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'- [x] Đọc tài liệu\n- [ ] Làm bài tập');
    const all=flatten(root);
    const inputs=all.filter(e=>e.tag==='input');
    const progress=all.find(e=>e.tag==='progress');
    const list=all.find(e=>e.className==='assistant-checklist');
    assert.equal(inputs.length,2);
    assert.equal(progress.value,1);
    inputs[1].checked=true;
    list.events.change();
    assert.equal(progress.value,2);
    assert.equal(inputs[1].attributes['aria-label'],'Làm bài tập');
});
test('headings, emphasis and safe markdown links render with their semantics',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'# H1\n## H2\n### H3\n#### H4\n*nghiêng* và **đậm**\n[Xem](/view/44) · [Web](https://example.test/doc)',new Set(),()=>{});
    const tags=flatten(root).map(e=>e.tag);
    for(const tag of ['h1','h2','h3','h4','em','strong']) assert.ok(tags.includes(tag),tag);
    const links=flatten(root).filter(e=>e.tag==='a');
    assert.equal(links.length,2);
    assert.equal(links[0].attributes.href,'/view/44');
    assert.equal(links[1].attributes.rel,'noopener noreferrer');
});
test('triple emphasis, six heading levels, quotes and rules render without leaking delimiters',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'***Java Backend***\n___Spring___\n##### H5\n###### H6\n> **Trích dẫn**\n---\n`a * b`');
    const all=flatten(root);
    assert.equal(all.filter(e=>['strong','em'].includes(e.tag)
        && e.children.some(child=>['strong','em'].includes(child.tag) && child.tag!==e.tag)).length,2);
    for(const tag of ['h5','h6','blockquote','hr','code']) assert.ok(all.some(e=>e.tag===tag),tag);
    assert.ok(all.some(e=>e.tag==='code' && e.textContent==='a * b'));
    assert.ok(!all.some(e=>e.tag==='#text' && e.textContent.includes('***')));
});
test('completed chunks retain formatting and literal stars in code and multiplication',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,['**Spr','ing Boot**',' và 2 * 3 = 6\n```text\na*b\n```'].join(''));
    const all=flatten(root);
    assert.ok(all.some(e=>e.tag==='strong' && flatten(e).some(child=>child.textContent==='Spring Boot')));
    assert.ok(all.some(e=>e.tag==='code' && e.textContent==='a*b'));
    assert.ok(all.some(e=>e.tag==='#text' && e.textContent.includes('2 * 3 = 6')));
});
test('valid markdown escapes are decoded without removing ordinary backslashes',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,'\\*không nghiêng\\* và C:\\temp\\file',new Set(),()=>{});
    assert.equal(flatten(root).filter(e=>e.tag==='em').length,0);
    const text=flatten(root).filter(e=>e.tag==='#text').map(e=>e.textContent).join('');
    assert.equal(text,'*không nghiêng* và C:\\temp\\file');
});
test('structured document results render cards and omit missing metadata',()=>{
    const root=new Element('div');
    const rendered=renderDocumentCards(document,root,[{
        title:'Tài liệu an toàn',authorName:'Nguyễn Văn A',categoryName:'CNTT',departmentName:'Khoa Công nghệ',
        viewCount:12,downloadCount:3,averageRating:4.5,ratingCount:2,publishedAt:'14/11/2026',
        viewUrl:'/view/44',downloadUrl:'/download/44'
    }],'Có 1 kết quả');
    assert.equal(rendered,true);
    const all=flatten(root);
    assert.ok(all.some(e=>e.tag==='article'));
    assert.equal(all.filter(e=>e.tag==='a').length,3);
    assert.equal(all.filter(e=>e.tag==='svg').length,6);
    assert.ok(all.filter(e=>e.tag==='svg').every(e=>e.attributes.class==='assistant-document-icon'));
    assert.equal(all.filter(e=>e.className==='assistant-document-badge').length,2);
    assert.ok(all.some(e=>e.className==='assistant-document-author' && e.attributes.title==='Nguyễn Văn A'));
    assert.ok(!all.some(e=>String(e.textContent).includes('null')));
});
test('structured result actions reject dangerous URLs',()=>{
    const root=new Element('div');
    renderDocumentCards(document,root,[{title:'XSS',viewUrl:'javascript:alert(1)',downloadUrl:'data:text/html,x'}],'');
    assert.equal(flatten(root).filter(e=>e.tag==='a').length,0);
});
test('published chatbot card uses the document cover route',()=>{
    const root=new Element('div');
    renderDocumentCards(document,root,[{id:44,title:'Spring',viewUrl:'/view/44',downloadUrl:'/download/44'}],'');
    const image=flatten(root).find(e=>e.tag==='img');
    assert.equal(image?.src,'/repository/44/cover');
    assert.equal(image?.loading,'lazy');
});

const savedCatalog = `### Mô hình AI hiện chưa phản hồi. Dưới đây là các tài liệu liên quan trong kho học liệu: (2 kết quả):

1. **[Lập trình hướng đối tượng với Java (Introduction to Programming Using Java - 9th Edition)](/view/44)**
   - **Tác giả/người đăng:** David J. Eck | **Danh mục:** Công nghệ thông tin | **Khoa/bộ môn:** Kỹ thuật phần mềm
   - 👁 **Lượt xem:** 575 | ⬇ **Lượt tải:** 168 | ⭐ **Đánh giá:** 4.8 ⭐ (4 đánh giá)
   - 📅 **Ngày đăng:** 18/09/2026
   - 🔗 [Xem tài liệu](/view/44) · [Tải xuống](/download/44)

1. **[Tài liệu chưa có đánh giá](/view/45)**
   - **Tác giả/người đăng:** Chưa rõ | **Danh mục:** Chưa phân loại | **Khoa/bộ môn:** Chưa gán khoa/bộ môn
   - 👁 **Lượt xem:** 0 | ⬇ **Lượt tải:** 0 | ⭐ **Đánh giá:** Chưa có đánh giá
   - 🔗 [Xem tài liệu](/view/45) · [Tải xuống](/download/45)`;

test('reloaded catalog history renders cards without structured document data',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,savedCatalog);
    const all=flatten(root);
    assert.equal(all.filter(e=>e.tag==='article').length,2);
    assert.ok(!all.some(e=>['ul','ol','li'].includes(e.tag)));
    assert.ok(all.some(e=>e.className==='assistant-document-title-link' && e.textContent==='Lập trình hướng đối tượng với Java'));
    assert.ok(all.some(e=>e.className==='assistant-document-subtitle' && e.textContent==='Introduction to Programming Using Java - 9th Edition'));
    assert.ok(all.some(e=>e.className==='assistant-document-stat assistant-document-stat-views' && e.attributes['aria-label']==='575 lượt đọc'));
    assert.ok(all.some(e=>e.className==='assistant-document-stat' && e.textContent==='Chưa có đánh giá'));
    assert.equal(all.filter(e=>e.className==='assistant-document-author').length,1);
});

test('nested catalog details stay in one ordered list so numbering continues',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,`### Các tài liệu mới nhất (2 kết quả):

1. **[Tài liệu một](/view/1)**
   - 👤 **Tác giả:** An | 📂 **Danh mục:** CNTT
   - 👁 **Lượt xem:** 10 | ⬇ **Lượt tải:** 2

1. **[Tài liệu hai](/view/2)**
   - 👤 **Tác giả:** Bình | 📂 **Danh mục:** Toán
   - 👁 **Lượt xem:** 4 | ⬇ **Lượt tải:** 1
`);
    const ordered=root.children.filter(e=>e.tag==='ol');
    assert.equal(ordered.length,1);
    assert.equal(ordered[0].children.filter(e=>e.tag==='li').length,2);
    assert.equal(ordered[0].children[0].children.filter(e=>e.tag==='ul').length,1);
    assert.equal(ordered[0].children[1].children.filter(e=>e.tag==='ul').length,1);
    assert.equal(flatten(root).filter(e=>e.tag==='ol').length,1);
});
test('saved catalogs with external or mismatched document links remain ordinary markdown',()=>{
    for(const content of [
        savedCatalog.replace('](/view/44)**','](https://evil.test/view/44)**'),
        savedCatalog.replace('](/download/44)','](/download/999)'),
        savedCatalog.replace('(2 kết quả):','(3 kết quả):')
    ]) {
        const root=new Element('div');
        renderMarkdown(document,root,content);
        assert.equal(flatten(root).filter(e=>e.tag==='article').length,0);
    }
});
test('stray ****, --, __ and literal \\n artifacts are cleaned without breaking code blocks',()=>{
    const root=new Element('div');
    renderMarkdown(document,root,
        '****Hướng dẫn ngắn:\\n- ** Spring Boot ** -- framework mạnh mẽ ____\n--\nGiữ nguyên `__init__` và `--help` trong code.');
    const all=flatten(root);
    const renderedText=all.map(e=>e.textContent).join('');
    assert.ok(!renderedText.includes('****'), 'no stray ****');
    assert.ok(!renderedText.includes('____'), 'no stray ____');
    assert.ok(!renderedText.includes('\\n'), 'no literal \\n');
    assert.ok(renderedText.includes('Spring Boot — framework mạnh mẽ'));
    assert.ok(all.some(e=>e.tag==='code' && e.textContent==='__init__'));
    assert.ok(all.some(e=>e.tag==='code' && e.textContent==='--help'));
    assert.ok(all.some(e=>e.tag==='strong' && flatten(e).some(c=>c.textContent==='Spring Boot')));
});
