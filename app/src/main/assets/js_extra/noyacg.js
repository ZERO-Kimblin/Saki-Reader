/**
 * NoyAcg（noymanga.com）书源 —— 协议移植自 Breeze-plugin-NoyAcg（deretame）。
 * 注意：站点强制要求登录（Cookie 会话）；图片域名强制 UA: NoyAcg/3.0。
 * 需在书源管理中使用账号登录后使用。
 */
class NoyAcg extends ComicSource {
    name = "NoyAcg";
    key = "noyacg";
    version = "1.0.0";
    minAppVersion = "1.6.0";
    url = "https://noymanga.com";

    _domains = [
        { api: "https://api.noymanga.com", img: "https://img.noymanga.com" },
        { api: "https://api.noyteam.online", img: "https://img.noyteam.online" },
        { api: "https://api.noy.asia", img: "https://img.noy.asia" }
    ];
    _d = 0;

    domain() { return this._domains[this._d % this._domains.length]; }

    headers(extra) {
        const h = {
            "User-Agent": "NoyAcg/3.0",
            "Accept": "application/json, text/plain, */*",
            "allow-adult": "both"
        };
        if (extra) Object.keys(extra).forEach(k => h[k] = extra[k]);
        return h;
    }

    async call(method, path, formBody) {
        let lastErr = null;
        for (let i = 0; i < this._domains.length; i++) {
            const d = this._domains[(this._d + i) % this._domains.length];
            try {
                let res;
                if (method === "POST") {
                    res = await Network.post(d.api + path,
                        this.headers({ "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8" }),
                        formBody || "");
                } else {
                    res = await Network.get(d.api + path, this.headers());
                }
                if (res.status < 200 || res.status >= 300) throw new Error("NoyAcg 请求失败（HTTP " + res.status + "）");
                let json;
                try { json = JSON.parse(res.body || "{}"); } catch (e) { throw new Error("NoyAcg 返回数据异常"); }
                if (json.status === "login") throw new Error("该源需要登录：请在书源管理中登录 NoyAcg 账号");
                if (json.status && json.status !== "ok") throw new Error(String(json.message || "NoyAcg 请求失败"));
                this._d = (this._d + i) % this._domains.length;
                return json;
            } catch (e) {
                lastErr = e;
                if (String(e && e.message || "").indexOf("需要登录") >= 0) throw e;
            }
        }
        throw lastErr || new Error("NoyAcg 请求失败");
    }

    form(obj) {
        return Object.keys(obj).map(k => encodeURIComponent(k) + "=" + encodeURIComponent(String(obj[k]))).join("&");
    }

    async fetchDetailRaw(id) {
        const d = this.domain();
        const json = await this.call("GET", "/api/v4/book/" + encodeURIComponent(id));
        return { json: json, baseImg: d.img };
    }

    card(item, baseImg) {
        const id = String(item.id == null ? "" : item.id).trim();
        const title = String(item.name || "").trim() || ("漫画 " + id);
        const author = String(item.author || "").trim();
        const status = item.status === 0 ? "短篇" : "连载中";
        const tags = Array.isArray(item.tags) ? item.tags : [];
        return new Comic({
            id: id,
            title: title,
            cover: id ? baseImg + "/" + id + "/m1.webp" : "",
            tags: tags,
            description: [author, status].filter(Boolean).join(" · ")
        });
    }

    search = {
        load: async (keyword, options, page) => {
            keyword = String(keyword || "").trim();
            page = Math.max(1, Number(page) || 1);
            const d = this.domain();
            const body = this.form({ value: keyword, mode: "0", sort: "0", type: "book", finished: "0", page: page });
            const json = await this.call("POST", "/api/v4/search/fetch", body);
            const list = Array.isArray(json.data) ? json.data : [];
            const total = Number(json.count || list.length);
            const comics = list.map(it => this.card(it, d.img)).filter(c => c.id);
            return { comics: comics, maxPage: Math.max(1, Math.ceil(total / 20)) };
        }
    };

    explore = [
        {
            title: "最新漫画", type: "multiPageComicList", load: async page => {
                page = Math.max(1, Number(page) || 1);
                const d = this.domain();
                const json = await this.call("POST", "/api/b1/booklist", this.form({ page: page, sort: "", finished: "" }));
                const raw = json.data || {};
                const list = Array.isArray(raw.info) ? raw.info
                    : (Array.isArray(raw.data) ? raw.data : (Array.isArray(json.info) ? json.info : []));
                const nested = raw.data || {};
                const comics = list.map(it => {
                    if (!it || typeof it !== "object") return null;
                    const id = String(it.Bid == null ? (it.bid == null ? (it.id == null ? it.book_id : it.id) : it.bid) : it.Bid).trim();
                    if (!id) return null;
                    const title = String(it.Bookname == null ? (it.bookname == null ? (it.name == null ? it.title : it.name) : it.bookname) : it.Bookname).trim() || ("漫画 " + id);
                    const author = String(it.Author || it.author || "").trim();
                    const status = Number(it.Status == null ? it.status : it.Status) === 0 ? "短篇" : "连载中";
                    const tags = String(it.Ptag || it.ptag || it.tags || "").split(/\s+/).filter(Boolean);
                    return new Comic({
                        id: id,
                        title: title,
                        cover: d.img + "/" + id + "/m1.webp",
                        tags: tags,
                        description: [author, status].filter(Boolean).join(" · ")
                    });
                }).filter(Boolean);
                const total = Number(raw.len == null ? (nested.len == null ? (json.len || list.length) : nested.len) : raw.len);
                return { comics: comics, maxPage: Math.max(1, Math.ceil(total / 20)) };
            }
        }
    ];

    comic = {
        loadInfo: async book => {
            const id = String(book || "").trim();
            const r = await this.fetchDetailRaw(id);
            const json = r.json;
            const info = (json.book && json.book.info) ? json.book.info : {};
            const title = String(info.Bookname || "").trim() || ("漫画 #" + id);
            const cover = id ? r.baseImg + "/" + id + "/m1.webp" : "";
            const author = String(info.Author || "").trim();
            const status = info.Status === 0 ? "短篇" : "连载中";
            const cats = (json.chapters && Array.isArray(json.chapters.categories)) ? json.chapters.categories : [];
            const dataMap = (json.chapters && json.chapters.data) ? json.chapters.data : {};
            const chapters = {};
            for (let ci = 0; ci < cats.length; ci++) {
                const cat = cats[ci] || {};
                const catId = String(cat.id == null ? "" : cat.id);
                const catName = String(cat.name || "").trim();
                const list = Array.isArray(dataMap[catId]) ? dataMap[catId] : [];
                for (let i = 0; i < list.length; i++) {
                    const ch = list[i] || {};
                    const cid = String(ch.id == null ? "" : ch.id).trim();
                    if (!cid) continue;
                    const cname = String(ch.name || ("第" + (i + 1) + "话")).trim();
                    chapters[cid] = catName ? (catName + "—" + cname) : cname;
                }
            }
            if (!Object.keys(chapters).length) {
                chapters["noChapterInfo"] = "第一章";
            }
            const tagObj = {};
            const otag = String(info.Otag || "").split(/\s+/).filter(Boolean);
            const ptag = String(info.Ptag || "").split(/\s+/).filter(Boolean);
            tagObj["作者"] = author ? [author] : [];
            if (ptag.length) tagObj["标签"] = ptag;
            if (otag.length) tagObj["分类"] = otag;
            return new ComicDetails({
                title: title,
                subtitle: author,
                cover: cover,
                description: String(info.Description || ""),
                tags: tagObj,
                chapters: chapters,
                url: "https://noymanga.com/book/" + id
            });
        },
        loadEp: async (book, chapterId) => {
            const id = String(book || "").trim();
            let cid = String(chapterId || "").trim();
            if (!id || !cid) throw new Error("章节参数无效");
            const r = await this.fetchDetailRaw(id);
            const json = r.json;
            const info = (json.book && json.book.info) ? json.book.info : {};
            let pageCount = 0;
            if (cid === "noChapterInfo") {
                pageCount = Number(info.Len || 1);
            } else {
                const dataMap = (json.chapters && json.chapters.data) ? json.chapters.data : {};
                const keys = Object.keys(dataMap);
                for (let i = 0; i < keys.length && !pageCount; i++) {
                    const list = Array.isArray(dataMap[keys[i]]) ? dataMap[keys[i]] : [];
                    for (let j = 0; j < list.length; j++) {
                        if (String(list[j].id) === cid) { pageCount = Number(list[j].count || 0); break; }
                    }
                }
                if (!pageCount) pageCount = Number(info.Len || 0);
            }
            if (!pageCount || pageCount < 1) throw new Error("章节页数未知，无法加载");
            const seg = cid === "noChapterInfo" ? "" : ("/" + cid);
            const images = [];
            for (let p = 1; p <= pageCount; p++) {
                images.push(r.baseImg + "/" + id + seg + "/" + p + ".webp");
            }
            return { images: images };
        },
        onImageLoad: () => ({ headers: { "User-Agent": "NoyAcg/3.0" } }),
        onThumbnailLoad: () => ({ headers: { "User-Agent": "NoyAcg/3.0" } })
    };

    account = {
        login: async (account, pwd) => {
            const body = this.form({ user: account, pass: pwd });
            let lastErr = null;
            for (let i = 0; i < this._domains.length; i++) {
                const d = this._domains[(this._d + i) % this._domains.length];
                try {
                    const res = await Network.post(d.api + "/api/login",
                        this.headers({ "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8" }), body);
                    if (res.status < 200 || res.status >= 300) {
                        lastErr = new Error("NoyAcg 登录失败（HTTP " + res.status + "）");
                        continue;
                    }
                    let json = {};
                    try { json = JSON.parse(res.body || "{}"); } catch (e) {}
                    if (json.status !== "ok") {
                        lastErr = new Error(String(json.message || "账号或密码错误，或当前线路不可用"));
                        continue;
                    }
                    this._d = (this._d + i) % this._domains.length;
                    this.saveData("account", String(account || ""));
                    return "ok";
                } catch (e) {
                    lastErr = e;
                }
            }
            throw lastErr || new Error("NoyAcg 登录失败");
        },
        logout: async () => {
            this.deleteData("account");
            return "ok";
        }
    };

    favorites = {
        multiFolder: false,
        _isFavorited: async (bid) => {
            for (let page = 1; page <= 10; page++) {
                const json = await this.call("POST", "/api/v4/favorites/get",
                    this.form({ page: page, class: "", filter: "" }));
                const raw = json.data || {};
                const list = Array.isArray(raw.data) ? raw.data : (Array.isArray(raw.info) ? raw.info : []);
                for (let i = 0; i < list.length; i++) {
                    const it = list[i] || {};
                    const id = String(it.Bid == null ?
                        (it.bid == null ? (it.id == null ? it.book_id : it.id) : it.bid) : it.Bid).trim();
                    if (id === bid) return true;
                }
                const total = Number(raw.count || list.length);
                if (list.length === 0 || page * 20 >= total) break;
            }
            return false;
        },
        addOrDelFavorite: async (comicId, folderId, isAdding) => {
            const bid = String(comicId || "").trim();
            if (!bid) throw new Error("作品 ID 无效");
            const current = await this.favorites._isFavorited(bid);
            if (current !== Boolean(isAdding)) {
                await this.call("POST", "/api/v4/favorites/toggle", this.form({ bid: bid }));
            }
            return "ok";
        },
        loadComics: async (page, folder) => {
            page = Math.max(1, Number(page) || 1);
            const json = await this.call("POST", "/api/v4/favorites/get",
                this.form({ page: page, class: "", filter: "" }));
            const raw = json.data || {};
            const list = Array.isArray(raw.data) ? raw.data : (Array.isArray(raw.info) ? raw.info : []);
            const baseImg = this.domain().img;
            const comics = list.map(it => {
                const bid = String(it.Bid == null ?
                    (it.bid == null ? (it.id == null ? it.book_id : it.id) : it.bid) : it.Bid).trim();
                if (!bid) return null;
                const title = String(it.Bookname == null ?
                    (it.bookname == null ? (it.name == null ? it.title : it.name) : it.bookname) : it.Bookname).trim() || ("漫画 " + bid);
                return new Comic({
                    id: bid,
                    title: title,
                    cover: baseImg + "/" + bid + "/m1.webp"
                });
            }).filter(Boolean);
            const total = Number(raw.count || list.length);
            return { comics: comics, maxPage: Math.max(1, Math.ceil(total / 20)) };
        }
    };
}
