// The parts of MagCrop that need the browser itself. Browser.kt declares them for Kotlin.
"use strict";

const magcrop = (() => {
    let announce = null;
    let receive = null;
    let collected = [];

    async function open(files) {
        const images = [...files].filter((file) => file.type.startsWith("image/"));
        if (!receive || images.length === 0) return;
        announce(images.length);
        const read = await Promise.all(images.map(async (file) => ({
            name: file.name,
            // The app reports an empty file as unreadable.
            data: new Int8Array(await file.arrayBuffer().catch(() => 0)),
        })));
        receive(read);
    }

    const input = document.createElement("input");
    input.type = "file";
    input.accept = "image/*";
    input.multiple = true;
    input.hidden = true;
    input.addEventListener("change", async () => {
        await open(input.files);
        // Otherwise picking the same file again would not be noticed.
        input.value = "";
    });
    document.body.append(input);

    addEventListener("dragover", (event) => event.preventDefault(), true);
    addEventListener("drop", (event) => {
        event.preventDefault();
        open(event.dataTransfer.files);
    }, true);
    addEventListener("paste", (event) => open(event.clipboardData.files), true);

    const crcTable = Uint32Array.from({ length: 256 }, (_, n) => {
        for (let bit = 0; bit < 8; bit++) n = n & 1 ? 0xEDB88320 ^ (n >>> 1) : n >>> 1;
        return n;
    });

    function crc32(bytes) {
        let crc = 0xFFFFFFFF;
        for (let i = 0; i < bytes.length; i++) crc = crcTable[(crc ^ bytes[i]) & 0xFF] ^ (crc >>> 8);
        return (crc ^ 0xFFFFFFFF) >>> 0;
    }

    /** Images are compressed already, so the archive only stores them. */
    function zip(files) {
        const now = new Date();
        const time = now.getHours() << 11 | now.getMinutes() << 5 | now.getSeconds() >> 1;
        const date = now.getFullYear() - 1980 << 9 | now.getMonth() + 1 << 5 | now.getDate();
        const parts = [];
        const directory = [];
        let offset = 0;
        for (const { name, data } of files) {
            const encoded = new TextEncoder().encode(name);
            const crc = crc32(data);
            // Both headers share these fields. Flag 0x800 marks names as UTF-8.
            const header = (signature, extra) => {
                const view = new DataView(new ArrayBuffer(extra ? 46 : 30));
                let at = 0;
                const put16 = (value) => { view.setUint16(at, value, true); at += 2; };
                const put32 = (value) => { view.setUint32(at, value, true); at += 4; };
                put32(signature);
                if (extra) put16(20);
                [20, 0x800, 0, time, date].forEach(put16);
                [crc, data.length, data.length].forEach(put32);
                [encoded.length, 0].forEach(put16);
                if (extra) {
                    [0, 0, 0].forEach(put16);
                    [0, offset].forEach(put32);
                }
                return view;
            };
            directory.push(header(0x02014B50, true), encoded);
            parts.push(header(0x04034B50, false), encoded, data);
            offset += 30 + encoded.length + data.length;
        }
        const size = directory.reduce((sum, part) => sum + part.byteLength, 0);
        const end = new DataView(new ArrayBuffer(22));
        end.setUint32(0, 0x06054B50, true);
        end.setUint16(8, files.length, true);
        end.setUint16(10, files.length, true);
        end.setUint32(12, size, true);
        end.setUint32(16, offset, true);
        return new Blob([...parts, ...directory, end], { type: "application/zip" });
    }

    return {
        onFiles(start, action) { announce = start; receive = action; },
        pick() { input.click(); },
        add(name, data) { collected.push({ name, data: new Uint8Array(data.buffer, data.byteOffset, data.byteLength) }); },
        save() {
            const files = collected;
            collected = [];
            if (files.length === 0) return;
            const single = files.length === 1;
            const link = document.createElement("a");
            link.href = URL.createObjectURL(single ? new Blob([files[0].data]) : zip(files));
            link.download = single ? files[0].name : "MagCrop.zip";
            link.click();
            setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
        },
        onBack(action) {
            // An extra history entry catches the back button, which would close the app otherwise.
            history.pushState(null, "");
            addEventListener("popstate", () => {
                if (action()) history.pushState(null, "");
                else history.back();
            });
        },
        showTheme(dark) {
            document.documentElement.style.colorScheme = dark ? "dark" : "light";
            for (const meta of document.querySelectorAll("meta[name=theme-color]")) meta.content = dark ? "#141218" : "#FEF7FF";
        },
        ready() { document.getElementById("splash")?.remove(); },
    };
})();

function showMessage(text) {
    const message = document.getElementById("message");
    if (message) message.textContent = text;
}

/** Tries two tiny modules with the newest features that the app needs: garbage collection and exceptions. */
function isSupported() {
    const header = [0, 0x61, 0x73, 0x6D, 1, 0, 0, 0];
    const struct = [1, 5, 1, 0x5F, 1, 0x78, 0];
    const tryCatch = [1, 4, 1, 0x60, 0, 0, 3, 2, 1, 0, 10, 8, 1, 6, 0, 6, 0x40, 0x19, 11, 11];
    return typeof WebAssembly === "object"
        && [struct, tryCatch].every((section) => WebAssembly.validate(new Uint8Array([...header, ...section])));
}

/** Waits for [promise], but only for some time. Gives undefined if it fails or takes longer. */
const within = (millis, promise) => Promise.race([promise.catch(() => undefined), new Promise((done) => setTimeout(done, millis))]);

/**
 * Changes to the newest version before the app starts, so nothing is lost by loading the page again.
 *
 * Returns whether the page is about to do so. Offline or on a slow connection, the version on this device starts.
 */
async function isReplaced() {
    const workers = navigator.serviceWorker;
    // Without a controller, the files come from the network and are new anyway.
    if (!workers?.controller) return false;
    const registration = await workers.getRegistration();
    if (!registration) return false;
    await within(2_000, registration.update());
    const next = registration.installing ?? registration.waiting;
    if (!next) return false;
    showMessage("Updating MagCrop…");
    const isReady = await within(20_000, new Promise((done) => {
        const check = () => {
            if (next.state !== "installing") done(next.state === "installed");
        };
        next.addEventListener("statechange", check);
        check();
    }));
    if (isReady) {
        const changed = new Promise((done) => workers.addEventListener("controllerchange", () => done(true), { once: true }));
        const agrees = await within(2_000, new Promise((done) => {
            const channel = new MessageChannel();
            channel.port1.onmessage = (event) => done(event.data);
            next.postMessage("activate", [channel.port2]);
        }));
        if (agrees && await within(5_000, changed)) {
            location.reload();
            return true;
        }
    }
    showMessage("Loading MagCrop…");
    return false;
}

async function start() {
    // Without the update, the app still works.
    if (await isReplaced().catch((error) => console.warn("Could not look for a new version:", error))) return;
    // Errors are no sign of an old browser: extensions and harmless layout warnings cause them too.
    if (!isSupported()) {
        showMessage("MagCrop needs a newer browser. Try the current version of Chrome, Edge, Firefox or Safari.");
        return;
    }
    const app = document.createElement("script");
    app.src = "magcrop.js";
    app.onerror = () => showMessage("MagCrop couldn't be loaded. Check your connection and reload the page.");
    document.body.append(app);
    setTimeout(() => showMessage("This is taking longer than usual. If nothing happens, reload the page."), 20_000);
}

start();

if ("serviceWorker" in navigator && location.hostname !== "localhost") {
    // Without it, the app still works while online.
    navigator.serviceWorker.register("sw.js").catch((error) => console.warn("Not available offline:", error));
}
