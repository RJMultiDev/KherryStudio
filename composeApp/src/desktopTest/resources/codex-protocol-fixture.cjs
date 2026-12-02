const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const readline = require('node:readline');

let signedIn = false;
let initialized = false;
let nextThread = 0;
const threads = new Map();
const write = (frame) => process.stdout.write(JSON.stringify(frame) + '\n');
const notify = (method, params) => write({ method, params });

readline.createInterface({ input: process.stdin }).on('line', (line) => {
    const { id, method, params = {} } = JSON.parse(line);
    const reply = (result = {}) => write({ id, result });
    if (method !== 'initialize' && method !== 'initialized') assert.ok(initialized);
    switch (method) {
        case 'initialize':
            assert.equal(params.capabilities.experimentalApi, true);
            reply();
            break;
        case 'initialized':
            initialized = true;
            break;
        case 'account/read':
            reply({ account: signedIn ? { type: 'chatgpt', email: 'fixture@example.test', planType: 'plus' } : null });
            break;
        case 'account/login/start':
            assert.equal(params.type, 'chatgpt');
            signedIn = true;
            notify('account/login/completed', { loginId: 'fixture', success: true });
            reply({ type: 'chatgpt', loginId: 'fixture', authUrl: 'https://auth.openai.com/authorize?state=fixture' });
            break;
        case 'account/logout':
            signedIn = false;
            reply();
            break;
        case 'model/list':
            assert.ok(signedIn);
            assert.equal(params.modelProvider, 'openai');
            reply(params.cursor ? { data: [{ model: 'gpt-6.2-sol' }] } : {
                nextCursor: 'page2', data: [{ model: 'gpt-6.2-astra' }, { model: 'hidden', hidden: true }],
            });
            break;
        case 'thread/start': {
            assert.ok(signedIn);
            assert.equal(params.ephemeral, true);
            assert.equal(params.sandbox, 'read-only');
            assert.equal(params.approvalPolicy, 'never');
            assert.deepEqual(params.environments, []);
            assert.equal(params.model, 'gpt-6.2-astra');
            const threadId = `thread-${++nextThread}`;
            threads.set(threadId, {});
            reply({ thread: { id: threadId, ephemeral: true, environments: [] } });
            break;
        }
        case 'thread/inject_items':
            assert.deepEqual(params.items.map(({ role }) => role), ['user', 'assistant']);
            assert.deepEqual(params.items[0].content.slice(1).map(part => part.image_url),
                ['data:image/png;base64,YQ==', 'data:image/jpeg;base64,Yg==']);
            assert.equal(params.items[1].content[0].type, 'output_text');
            threads.get(params.threadId).injected = true;
            reply();
            break;
        case 'turn/start': {
            const { threadId, input } = params;
            assert.deepEqual(params.environments, []);
            const turnId = `turn-${threadId}`;
            const item = { type: 'agentMessage', id: 'agent', text: '第一段继续' };
            if (input[0].text === 'cancel') {
                reply({ turn: { id: turnId, status: 'inProgress' } });
                notify('item/agentMessage/delta', { threadId, turnId, itemId: item.id, delta: '等待中' });
                break;
            }
            assert.equal(threads.get(threadId).injected, true);
            assert.deepEqual(input.slice(1).map(part => part.url),
                ['data:image/png;base64,YQ==', 'data:image/jpeg;base64,Yg==']);
            notify('item/agentMessage/delta', { threadId, turnId, itemId: item.id, delta: '第一段' });
            reply({ turn: { id: turnId, status: 'inProgress' } });
            notify('item/completed', { threadId, turnId, item });
            notify('turn/completed', { threadId, turn: { id: turnId, status: 'completed', items: [item] } });
            break;
        }
        case 'turn/interrupt':
            assert.equal(params.turnId, `turn-${params.threadId}`);
            fs.writeFileSync(path.join(process.env.CODEX_HOME, 'interrupted'), params.threadId);
            reply();
            break;
        case 'thread/unsubscribe':
            threads.delete(params.threadId);
            reply();
            break;
        default:
            throw new Error('Unexpected method: ' + method);
    }
});
