const fs = require("node:fs");
const http = require("node:http");
const https = require("node:https");
const { pipeline } = require("node:stream/promises");

let sentHeaders = false;

function sendHeader(data) {
    process.stdout.write(JSON.stringify(data) + "\n");
}

async function main() {
    const input = fs.readFileSync(0);
    if (Number(process.versions.node.split(".")[0]) < 22) {
        throw Object.assign(new Error(), {code: "NODE_VERSION"});
    }

    const split = input.indexOf(10);
    if (split < 0) throw new Error("missing request metadata");
    const spec = JSON.parse(input.toString("utf8", 0, split));
    const body = input.subarray(split + 1);
    const url = new URL(spec.url);
    const localHttp = url.protocol === "http:";
    const transport = localHttp ? http : https;
    const headers = spec.headers;
    if (!headers.some(([name]) => name.toLowerCase() === "host")) {
        headers.push(["Host", url.host]);
    }
    if (body.length && !headers.some(([name]) => name.toLowerCase() === "content-length")) {
        headers.push(["Content-Length", String(body.length)]);
    }

    await new Promise((resolve, reject) => {
        const request = transport.request(url, {
            method: spec.method,
            headers: headers.flat(),
            // The application permits plain HTTP for local providers only.
            agent: localHttp ? new http.Agent() : undefined,
        });
        const connectTimer = spec.connectTimeoutMillis == null ? null : setTimeout(() => {
            request.destroy(Object.assign(new Error(), {code: "CONNECT_TIMEOUT"}));
        }, spec.connectTimeoutMillis);
        const clearConnectTimer = () => clearTimeout(connectTimer);
        request.once("socket", (socket) => {
            const event = localHttp ? "connect" : "secureConnect";
            if (socket.connecting || (!localHttp && socket.secureConnecting)) {
                socket.once(event, clearConnectTimer);
            } else {
                clearConnectTimer();
            }
        });
        if (spec.socketTimeoutMillis != null) {
            request.setTimeout(spec.socketTimeoutMillis, () => {
                request.destroy(Object.assign(new Error(), {code: "SOCKET_TIMEOUT"}));
            });
        }
        request.once("error", (error) => {
            clearConnectTimer();
            reject(error);
        });
        request.once("response", (response) => {
            clearConnectTimer();
            sendHeader({
                status: response.statusCode,
                headers: response.headersDistinct,
                protocol: response.httpVersion,
            });
            sentHeaders = true;
            pipeline(response, process.stdout, {end: false}).then(resolve, reject);
        });
        request.end(body.length ? body : undefined);
    });
}

main().catch((error) => {
    if (!sentHeaders) {
        const code = typeof error.code === "string" && /^[A-Z0-9_]+$/.test(error.code)
            ? error.code
            : "REQUEST_FAILED";
        sendHeader({error: code});
    }
    process.exitCode = 1;
});
