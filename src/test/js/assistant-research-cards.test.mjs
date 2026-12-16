import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../main/resources/static/js/assistant.js', import.meta.url), 'utf8');
test('frontend does not invent course sources or query book catalogs by title', () => {
    assert.doesNotMatch(source, /https:\/\/(?:cs50\.harvard\.edu|www\.coursera\.org)\//);
    assert.doesNotMatch(source, /openlibrary\.org\/search\.json|covers\.openlibrary\.org/);
});
const parser = source.slice(source.indexOf('function parseResearchResourceRow('),
    source.indexOf('function renderWebResourceCards('));
const context = vm.createContext({ URL });
vm.runInContext(parser + '\nglobalThis.parseResearchResourceRow = parseResearchResourceRow;'
    + '\nglobalThis.splitResearchResources = splitResearchResources;', context);

test('research source cards preserve verified metadata without displaying tracking links', () => {
    const row = '- [CS50 Python](https://cs50.harvard.edu/python/) | Khóa nhập môn Python. | Harvard University | 10 tuần';
    const card = context.parseResearchResourceRow(row);
    assert.equal(card.title, 'CS50 Python');
    assert.equal(card.domain, 'cs50.harvard.edu');
    assert.equal(card.description, 'Khóa nhập môn Python.');
    assert.equal(card.instructor, 'Harvard University');
    assert.equal(card.duration, '10 tuần');
    assert.equal(context.parseResearchResourceRow('- [Old](https://example.org/old)').description, '');
    assert.equal(context.parseResearchResourceRow('- [EduRepo](http://unsafe.example/file)'), null);
    const book = context.parseResearchResourceRow('- [Java Book](https://publisher.example/java) | Guide | Author |  | https://publisher.example/cover.jpg | BOOK');
    assert.equal(book.imageUrl, 'https://publisher.example/cover.jpg');
    assert.equal(book.resourceType, 'BOOK');
    assert.equal(context.parseResearchResourceRow('- [Bad](https://publisher.example/java) |  |  |  | https://other.example/cover.jpg | BOOK').imageUrl, null);
});

test('EduRepo cards show actual statistics and leave external sources without EduRepo metrics', () => {
    const card = context.parseResearchResourceRow('- [EduRepo · Java](\/view/12) | Giáo trình | Tác giả |  | 1240 | 86 | 4.6 | 32');
    assert.equal(card.internal, true);
    assert.equal(card.viewCount, 1240);
    assert.equal(card.downloadCount, 86);
    assert.equal(card.averageRating, 4.6);
    assert.equal(card.ratingCount, 32);
    const unrated = context.parseResearchResourceRow('- [EduRepo · SQL](\/view/13) |  |  |  | 0 | 0 | - | 0');
    assert.equal(unrated.ratingCount, 0);
    assert.equal(unrated.averageRating, null);
    assert.equal(context.parseResearchResourceRow('- [Web](https://example.org/) |  |  |  | 9 | 8 | 4.0 | 2'), null);
});

test('research cards recover trailing sources when the heading is missing', () => {
    const answer = 'Học Python qua ví dụ và bài tập.\n'
        + '- [EduRepo · Think Python](http://localhost:8080/view/72) | Sách nhập môn | Allen B. Downey |  | 638 | 181 | 4.7 | 3\n'
        + '- [CS50 Python](https://cs50.harvard.edu/python/) | Khóa học Python | Harvard University | 10 tuần';
    const parsed = context.splitResearchResources(answer);
    assert.equal(parsed.prefix, 'Học Python qua ví dụ và bài tập.');
    assert.equal(parsed.resources.length, 2);
    assert.equal(parsed.resources[0].url, '/view/72');
    assert.equal(parsed.resources[1].domain, 'cs50.harvard.edu');
    assert.equal(context.parseResearchResourceRow('- [CS50](https://cs50.harvard.edu/python/) | | |').title, 'CS50');
    assert.equal(context.parseResearchResourceRow('- [Bad](http://evil.example/course)'), null);
});

test('extended 9-field internet resource rows and incremental stream renderer are valid', () => {
    const row = '- [Spring Boot Reference](https://docs.spring.io/spring-boot/) | Tài liệu chính thức miễn phí cho người mới. | Spring Documentation | Miễn phí |  | DOCUMENTATION | Spring Documentation | Cơ bản |  | ';
    const card = context.parseResearchResourceRow(row);
    assert.equal(card.title, 'Spring Boot Reference');
    assert.equal(card.domain, 'docs.spring.io');
    assert.equal(card.resourceType, 'DOCUMENTATION');
    assert.equal(card.platform, 'Spring Documentation');
    assert.equal(card.level, 'Cơ bản');
    assert.equal(card.duration, 'Miễn phí');
    assert.equal(card.internal, false);
    assert.match(source, /updateStreamingMarkdown\(document,\s*streamTarget,\s*streamedText/);
    assert.match(source, /INTERNAL_ADVICE_FALLBACK/);
    assert.match(source, /GENERAL_ADVICE_FALLBACK/);
});

test('legacy hybrid cards load current published statistics in one request', async () => {
    const helpers = source.slice(source.indexOf('function documentCardStatsText('),
        source.indexOf('function renderHybridPrefix('));
    const calls = [];
    const legacy = vm.createContext({
        fetch: async url => {
            calls.push(url);
            return { ok: true, json: async () => ({12: {viewCount: 1240, downloadCount: 86,
                averageRating: 4.6, ratingCount: 32}}) };
        }
    });
    vm.runInContext(helpers + '\nglobalThis.hydrate = hydrateDocumentCardStats;', legacy);
    const first = {textContent: '', hidden: true};
    const second = {textContent: '', hidden: true};
    legacy.hydrate([{id: 12, node: first}, {id: 12, node: second}]);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(calls.length, 1);
    assert.equal(calls[0], '/api/assistant/document-card-stats?ids=12');
    assert.match(first.textContent, /1\.240 lượt đọc.*86 lượt tải.*4,6\/5 \(32 đánh giá\)/);
    assert.equal(second.textContent, first.textContent);
    assert.equal(first.hidden, false);
});
