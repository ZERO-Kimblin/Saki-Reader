/**
 * 再漫画（zaimanhua.com）书源 —— 协议移植自 Breeze-plugin-zaiManHuan（deretame）。
 * 公开 v4 API：搜索 / 详情 / 章节图片，免登录即可读取公开章节。
 * API 基地址：https://v4api.zaimanhua.com/app/v1
 */
class Zaimanhua extends ComicSource {
    name = "再漫画";
    key = "zaimanhua";
    version = "1.0.0";
    minAppVersion = "1.6.0";
    url = "https://www.zaimanhua.com";
    apiBase = "https://v4api.zaimanhua.com/app/v1";
    imageBase = "https://www.zaimanhua.com";

    _ua = "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    _clientId = "";

    clientId() {
        if (!this._clientId) {
            let s = "saki-";
            for (let i = 0; i < 24; i++) s += Math.floor(Math.random() * 16).toString(16);
            this._clientId = s;
        }
        return this._clientId;
    }

    headers(extra) {
        const token = this.loadData("token");
        const h = {
            "User-Agent": this._ua,
            "Accept": "application/json",
            "Platform": "android",
            "X-Client-ID": this.clientId(),
            "AppVersion": "2.3.7",
            "BuildNumber": "1502277",
            "Channel": "101_01_01_000"
        };
        if (token) h["Authorization"] = "Bearer " + token;
        if (extra) Object.keys(extra).forEach(k => { h[k] = extra[k]; });
        return h;
    }

    form(obj) {
        return Object.keys(obj).map(k => encodeURIComponent(k) + "=" + encodeURIComponent(String(obj[k]))).join("&");
    }

    md5Hex(text) {
        return Convert.hexEncode(Convert.md5(Convert.encodeUtf8(String(text || ""))));
    }

    apiUrl(path, biz) {
        const params = {
            platform: "android",
            timestamp: String(Math.floor(Date.now() / 1000)),
            _v: "2.3.7",
            _c: "101_01_01_000"
        };
        Object.keys(biz || {}).forEach(k => {
            if (biz[k] !== undefined && biz[k] !== null) params[k] = String(biz[k]);
        });
        const qs = Object.keys(params)
            .map(k => encodeURIComponent(k) + "=" + encodeURIComponent(params[k]))
            .join("&");
        return this.apiBase + path + "?" + qs;
    }

    async api(path, biz) {
        const res = await Network.get(this.apiUrl(path, biz), this.headers());
        if (res.status !== 200 || !res.body) throw new Error("再漫画请求失败（HTTP " + res.status + "）");
        let json;
        try { json = JSON.parse(res.body); } catch (e) { throw new Error("再漫画返回数据异常"); }
        if (Number(json.errno) !== 0) throw new Error("再漫画接口错误：" + String(json.errmsg || json.errno));
        return json.data;
    }

    idOf(raw) {
        const s = String(raw == null ? "" : raw).trim();
        const m = /^M_(\d+)$/i.exec(s);
        return m ? m[1] : s;
    }

    listOf(v) {
        if (Array.isArray(v)) return v.map(x => String(x == null ? "" : x).trim()).filter(Boolean);
        if (typeof v === "string") return v.split(/[\/、,，\s]+/).map(s => s.trim()).filter(Boolean);
        return [];
    }

    card(item) {
        const id = this.idOf(item.comic_id != null ? item.comic_id : item.id);
        const title = String(item.title || item.name || "").trim() || ("漫画 " + id);
        const authors = this.listOf(item.authors);
        const types = this.listOf(item.types);
        const status = String(item.status == null ? "" : item.status).trim();
        const cover = String(item.coverUrl || item.cover || "").trim();
        return new Comic({
            id: id,
            title: title,
            cover: cover,
            tags: types,
            description: [status, authors.join(" / ")].filter(Boolean).join(" · ")
        });
    }

    search = {
        load: async (keyword, options, page) => {
            keyword = String(keyword || "").trim();
            page = Math.max(1, Number(page) || 1);
            const data = await this.api("/search/unified", {
                keyword: keyword, type: "comic", page: page, pageSize: 20
            });
            const list = Array.isArray(data.list) ? data.list : [];
            const total = Number(data.total || list.length);
            const comics = list.map(it => this.card(it)).filter(c => c.id);
            return { comics: comics, maxPage: Math.max(1, Math.ceil(total / 20)) };
        }
    };

    explore = [
        {
            title: "最近更新", type: "multiPageComicList", load: async page => {
                page = Math.max(1, Number(page) || 1);
                const data = await this.api("/comic/update/list/20/" + page);
                const rows = Array.isArray(data) ? data : (Array.isArray(data && data.list) ? data.list : []);
                const comics = rows.map(it => this.card(it)).filter(c => c.id);
                return { comics: comics, maxPage: page + (comics.length >= 20 ? 1 : 0) };
            }
        }
    ];

    comic = {
        loadInfo: async book => {
            const id = this.idOf(book);
            const root = await this.api("/comic/detail/" + encodeURIComponent(id));
            const detail = (root && root.data) ? root.data : root;
            const groups = Array.isArray(detail.chapters) ? detail.chapters : [];
            const chapters = {};
            // 接口返回新→旧分组：反转后从旧到新排列
            for (let gi = groups.length - 1; gi >= 0; gi--) {
                const g = groups[gi] || {};
                const list = Array.isArray(g.data) ? g.data : [];
                for (let i = 0; i < list.length; i++) {
                    const ch = list[i] || {};
                    const cid = String(ch.chapter_id == null ? "" : ch.chapter_id).trim();
                    if (!cid) continue;
                    const cname = String(ch.chapter_title || ("第" + (i + 1) + "话")).trim();
                    chapters[cid] = cname;
                }
            }
            const title = String(detail.title || "").trim() || ("漫画 #" + id);
            const cover = String(detail.cover || "").trim();
            const author = this.listOf(detail.authors).join(" / ");
            const status = String(detail.status == null ? "" : detail.status).trim();
            return new ComicDetails({
                title: title,
                subtitle: [author, status].filter(Boolean).join(" · "),
                cover: cover,
                description: String(detail.description || ""),
                tags: { "作者": this.listOf(detail.authors), "分类": this.listOf(detail.types) },
                chapters: chapters,
                url: "https://www.zaimanhua.com/info/" + id
            });
        },
        loadEp: async (book, chapterId) => {
            const id = this.idOf(book);
            const cid = String(chapterId || "").trim();
            if (!id || !cid) throw new Error("章节参数无效");
            const root = await this.api("/comic/chapter/" + encodeURIComponent(id) + "/" + encodeURIComponent(cid));
            const node = (root && root.data) ? root.data : root;
            if (node && node.canRead === false) throw new Error("该章节需要登录或购买后阅读");
            let images = [];
            if (Array.isArray(node.page_url_hd) && node.page_url_hd.length) images = node.page_url_hd;
            else if (Array.isArray(node.page_url)) images = node.page_url;
            images = images.map(u => String(u || "").trim()).filter(Boolean);
            if (!images.length) throw new Error("该章节暂时无法读取（可能需要登录或已下架）");
            return { images: images };
        },
        onImageLoad: () => ({
            headers: {
                "User-Agent": this._ua,
                "Referer": "https://www.zaimanhua.com/",
                "Accept": "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
            }
        }),
        onThumbnailLoad: () => ({
            headers: {
                "User-Agent": this._ua,
                "Referer": "https://www.zaimanhua.com/"
            }
        })
    };

    account = {
        login: async (account, pwd) => {
            const qs = this.form({
                platform: "android",
                timestamp: String(Math.floor(Date.now() / 1000)),
                _v: "2.3.7",
                _c: "101_01_01_000"
            });
            const res = await Network.post(
                "https://account-api.zaimanhua.com/v1/login/passwd?" + qs,
                this.headers({ "Content-Type": "application/x-www-form-urlencoded;charset=utf-8" }),
                this.form({ username: account, passwd: this.md5Hex(pwd) })
            );
            if (res.status < 200 || res.status >= 300) throw new Error("再漫画登录失败（HTTP " + res.status + "）");
            let json = {};
            try { json = JSON.parse(res.body || "{}"); } catch (e) {}
            if (Number(json.errno) !== 0) throw new Error(String(json.errmsg || "再漫画登录失败"));
            const user = (json.data && json.data.user) || json.data || {};
            const token = String(user.token || "").trim();
            if (!token) throw new Error("登录成功但未返回 token");
            this.saveData("token", token);
            this._clientId = "";
            return "ok";
        },
        logout: async () => {
            this.deleteData("token");
            return "ok";
        }
    };

    favorites = {
        multiFolder: false,
        addOrDelFavorite: async (comicId, folderId, isAdding) => {
            const id = this.idOf(comicId);
            if (!id) throw new Error("作品 ID 无效");
            await this.api(isAdding ? "/comic/sub/add" : "/comic/sub/del", { comic_id: id, source: "1" });
            return "ok";
        },
        loadComics: async (page, folder) => {
            page = Math.max(1, Number(page) || 1);
            const data = await this.api("/comic/sub/list", { page: page, size: 30 });
            const node = data && typeof data === "object" ? data : {};
            const list = Array.isArray(node.subList) ? node.subList : (Array.isArray(node.list) ? node.list : []);
            const comics = list.map(it => {
                const rawId = String(it.id == null ? (it.comic_id == null ? it.comicId : it.comic_id) : it.id).trim();
                const id = this.idOf(rawId);
                if (!id || /^N_/i.test(rawId)) return null;
                return new Comic({
                    id: id,
                    title: String(it.title || it.name || ("漫画 " + id)).trim(),
                    cover: String(it.coverUrl || it.cover || it.cover_url || "").trim()
                });
            }).filter(Boolean);
            const total = Number(node.total || 0);
            return { comics: comics, maxPage: Math.max(1, Math.ceil(total / 30)) };
        }
    };
}
