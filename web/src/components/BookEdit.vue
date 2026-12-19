<template>
  <el-dialog
    :title="isAdd ? '保存书籍' : '编辑书籍'"
    :visible.sync="show"
    :width="dialogSmallWidth"
    :top="dialogTop"
    :fullscreen="$store.state.miniInterface"
    :class="
      isWebApp && !$store.getters.isNight ? 'status-bar-light-bg-dialog' : ''
    "
    v-if="$store.getters.isNormalPage"
    :before-close="cancel"
  >
    <div
      class="book-edit-container"
      :style="{ maxHeight: dialogContentHeight + 'px' }"
    >
      <div class="edit-header">
        <div class="cover-box" @click="triggerCoverUpload" title="点击更换封面">
          <el-image
            class="cover-img"
            :src="getCover(displayCoverUrl, true)"
            :key="displayCoverUrl || form.bookUrl"
            fit="cover"
          ></el-image>
          <div class="cover-mask">更换封面</div>
          <input
            ref="coverInputRef"
            type="file"
            accept="image/jpg, image/png, image/jpeg, image/webp"
            @change="onCoverFileChange"
            style="display:none"
          />
        </div>
        <div class="basic-fields">
          <div class="field-row">
            <span class="field-label">书名：</span>
            <el-input
              v-model="form.name"
              size="small"
              placeholder="请输入书籍名称"
              clearable
            ></el-input>
          </div>
          <div class="field-row">
            <span class="field-label">作者：</span>
            <el-input
              v-model="form.author"
              size="small"
              placeholder="请输入作者名称（可留空）"
              clearable
            ></el-input>
          </div>
          <div class="field-row">
            <span class="field-label">分组：</span>
            <el-select
              v-model="selectedGroups"
              size="small"
              multiple
              filterable
              collapse-tags
              placeholder="未分组"
              class="group-select"
            >
              <el-option
                v-for="bookGroup in bookGroupSetList"
                :key="'edit-group-' + bookGroup.groupId"
                :label="bookGroup.groupName"
                :value="bookGroup.groupId"
              ></el-option>
            </el-select>
            <el-button
              type="text"
              size="mini"
              class="inline-action-btn"
              @click="openGroupManage"
              >管理</el-button
            >
          </div>
          <div class="cover-actions" v-if="form.customCoverUrl">
            <el-button
              type="text"
              size="mini"
              @click="resetCustomCover"
              class="reset-cover-btn"
              >恢复默认封面</el-button
            >
          </div>
        </div>
      </div>

      <div class="rename-notice" v-if="isFolderRenameNeeded && !isAdd">
        <i class="el-icon-info"></i>
        <span>
          保存后将自动把书籍数据文件夹从
          <code>{{ originalFolderName }}</code> 重命名为
          <code>{{ targetFolderName }}</code>
          ，并同步更新文件路径、缓存和书签关联。
        </span>
      </div>

      <div class="section-block">
        <div class="section-title">标签 / 分类</div>
        <div class="tag-editor">
          <el-tag
            v-for="(tag, idx) in kindTags"
            :key="'kind-tag-' + idx"
            size="small"
            closable
            :effect="$store.getters.isNight ? 'dark' : 'light'"
            class="kind-tag"
            @close="removeKindTag(idx)"
            >{{ tag }}</el-tag
          >
          <el-input
            v-if="tagInputVisible"
            ref="tagInputRef"
            v-model="tagInputValue"
            size="mini"
            class="tag-input"
            placeholder="输入标签后回车"
            @keyup.enter.native="confirmKindTag"
            @blur="confirmKindTag"
          ></el-input>
          <el-button
            v-else
            size="mini"
            class="add-tag-btn"
            @click="showTagInput"
            >+ 添加标签</el-button
          >
        </div>
      </div>

      <div class="section-block" v-if="isShowTocRule">
        <div class="section-title-row">
          <span class="section-title">目录规则（分章规则）</span>
          <el-button
            type="text"
            size="mini"
            :disabled="previewLoading"
            @click="previewChapterList"
            >{{ previewLoading ? "解析中..." : "刷新目录预览" }}</el-button
          >
        </div>
        <div class="toc-rule-controls">
          <el-select
            v-model="selectedPresetRule"
            size="small"
            filterable
            clearable
            placeholder="选择内置规则"
            class="rule-select"
            @change="onPresetRuleChange"
          >
            <el-option
              v-for="(rule, index) in tocRuleList"
              :key="'edit-toc-rule-' + index"
              :label="rule.name"
              :value="rule.rule"
            ></el-option>
          </el-select>
          <el-input
            type="textarea"
            :rows="2"
            v-model="form.tocUrl"
            size="small"
            :placeholder="
              isLocalTxt
                ? '可选择上方内置规则，或输入自定义分章正则（留空将自动识别）'
                : '请选择 Epub 章节解析方式'
            "
          ></el-input>
        </div>
        <div class="rule-tip" v-if="isTocRuleChanged && !isAdd">
          <i class="el-icon-warning-outline"></i>
          <span>保存后将按新规则重新分章，并自动重定位阅读进度与书签。</span>
        </div>
        <div class="chapter-preview" v-if="previewChapters !== null">
          <div class="chapter-preview-title">
            章节预览（共 {{ previewChapters.length }} 章）
          </div>
          <div class="chapter-preview-list">
            <p
              v-for="(chapter, index) in previewChapters.slice(0, 200)"
              :key="'preview-ch-' + index"
            >
              {{ index + 1 }}. {{ chapter.title }}
            </p>
            <p v-if="previewChapters.length > 200" class="more-chapters-tip">
              ... 其余 {{ previewChapters.length - 200 }} 章已省略
            </p>
          </div>
        </div>
      </div>

      <div class="section-block">
        <div class="section-title">简介</div>
        <el-input
          type="textarea"
          :rows="3"
          v-model="form.intro"
          size="small"
          placeholder="请输入书籍简介（可选）"
        ></el-input>
      </div>
    </div>

    <div slot="footer" class="dialog-footer">
      <el-button
        size="medium"
        class="float-left"
        @click="openRawJsonEditor"
        :disabled="saving"
        >高级编辑 (JSON)</el-button
      >
      <el-button size="medium" @click="cancel" :disabled="saving"
        >取消</el-button
      >
      <el-button
        type="primary"
        size="medium"
        :loading="saving"
        @click="submitEdit"
        >{{ isAdd ? "保存并加入书架" : "保存" }}</el-button
      >
    </div>
  </el-dialog>
</template>

<script>
import { mapGetters } from "vuex";
import Axios from "../plugins/axios";
import eventBus from "../plugins/eventBus";

const INVALID_NAME_REGEX = /[\\/:*?"<>|\r\n]/;

export default {
  model: {
    prop: "show",
    event: "setShow"
  },
  name: "BookEdit",
  props: ["show", "book", "isAdd", "onSuccess"],
  data() {
    return {
      form: {},
      originalBook: {},
      selectedGroups: [],
      kindTags: [],
      tagInputVisible: false,
      tagInputValue: "",
      selectedPresetRule: "",
      previewChapters: null,
      previewLoading: false,
      saving: false
    };
  },
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop", "dialogContentHeight"]),
    bookGroupSetList() {
      return this.$store.state.bookGroupList.filter(v => v.groupId > 0);
    },
    displayCoverUrl() {
      return this.form.customCoverUrl || this.form.coverUrl || "";
    },
    isLocalTxt() {
      return (
        this.form &&
        this.form.origin === "loc_book" &&
        this.form.originName &&
        this.form.originName.toLowerCase().endsWith(".txt")
      );
    },
    isLocalEpub() {
      return (
        this.form &&
        this.form.origin === "loc_book" &&
        this.form.originName &&
        this.form.originName.toLowerCase().endsWith(".epub")
      );
    },
    isShowTocRule() {
      return this.isLocalTxt || this.isLocalEpub;
    },
    tocRuleList() {
      if (this.isLocalTxt) {
        return this.$store.state.txtTocRules || [];
      }
      if (this.isLocalEpub) {
        return [
          { name: "根据 Spin 获取章节，使用 Toc 补充章节名", rule: "spin+toc" },
          { name: "根据 Spin 获取章节，强制使用 Toc 章节名", rule: "spin<toc" },
          { name: "根据 Spin 获取章节", rule: "spin" },
          { name: "根据 Toc 获取章节，使用 Spin 补充章节名", rule: "toc+spin" },
          { name: "根据 Toc 获取章节，强制使用 Spin 章节名", rule: "toc<spin" },
          { name: "根据 Toc 获取章节", rule: "toc" }
        ];
      }
      return [];
    },
    originalFolderName() {
      return (
        (this.originalBook.name || "") + "_" + (this.originalBook.author || "")
      );
    },
    targetFolderName() {
      return (
        (this.form.name || "").trim() + "_" + (this.form.author || "").trim()
      );
    },
    isFolderRenameNeeded() {
      if (!this.originalBook || !this.originalBook.name) return false;
      return (
        (this.form.name || "").trim() !== (this.originalBook.name || "") ||
        (this.form.author || "").trim() !== (this.originalBook.author || "")
      );
    },
    isTocRuleChanged() {
      if (!this.isShowTocRule) return false;
      return (
        (this.form.tocUrl || "").trim() !==
        (this.originalBook.tocUrl || "").trim()
      );
    }
  },
  watch: {
    show(isVisible) {
      if (isVisible) {
        this.initForm();
      } else {
        this.previewChapters = null;
        this.previewLoading = false;
        this.saving = false;
        this.tagInputVisible = false;
        this.tagInputValue = "";
      }
    }
  },
  methods: {
    initForm() {
      const src = this.book ? { ...this.book } : {};
      delete src["variableMap$delegate"];
      this.originalBook = { ...src };
      this.form = {
        ...src,
        name: src.name || "",
        author: src.author || "",
        kind: src.kind || "",
        intro: src.intro || "",
        tocUrl: src.tocUrl || "",
        customCoverUrl: src.customCoverUrl || ""
      };
      // Populate selected group IDs from bitmask
      const groupMask = src.group || 0;
      this.selectedGroups = this.bookGroupSetList
        .filter(g => (g.groupId & groupMask) !== 0)
        .map(g => g.groupId);
      // Populate kind tags
      this.kindTags = (src.kind || "")
        .split(/[,，]/)
        .map(v => v.trim())
        .filter(Boolean);
      // Sync preset rule dropdown if current tocUrl matches one
      const matchedRule = this.tocRuleList.find(
        r => r.rule === this.form.tocUrl
      );
      this.selectedPresetRule = matchedRule ? matchedRule.rule : "";
      this.previewChapters = null;
    },
    cancel() {
      if (this.saving) return;
      this.$emit("setShow", false);
    },
    openGroupManage() {
      eventBus.$emit("showBookGroupDialog", false);
    },
    triggerCoverUpload() {
      this.$refs.coverInputRef &&
        this.$refs.coverInputRef.dispatchEvent(new MouseEvent("click"));
    },
    onCoverFileChange(event) {
      if (!event.target || !event.target.files || !event.target.files.length) {
        return;
      }
      const rawFile = event.target.files[0];
      event.target.value = null;
      const param = new FormData();
      param.append("file", rawFile);
      param.append("type", "covers");
      Axios.post(this.api + "/uploadFile", param, {
        headers: { "Content-Type": "multipart/form-data" }
      }).then(
        res => {
          if (res.data.isSuccess && res.data.data && res.data.data.length) {
            this.$set(this.form, "customCoverUrl", res.data.data[0]);
            this.$message.success("封面上传成功，保存后生效");
          } else {
            this.$message.error("上传封面失败");
          }
        },
        error => {
          this.$message.error("上传封面失败 " + (error && error.toString()));
        }
      );
    },
    resetCustomCover() {
      this.$set(this.form, "customCoverUrl", "");
    },
    showTagInput() {
      this.tagInputVisible = true;
      this.$nextTick(() => {
        if (this.$refs.tagInputRef && this.$refs.tagInputRef.$refs.input) {
          this.$refs.tagInputRef.$refs.input.focus();
        }
      });
    },
    confirmKindTag() {
      const raw = (this.tagInputValue || "").trim();
      if (raw) {
        const parts = raw
          .split(/[,，]/)
          .map(v => v.trim())
          .filter(Boolean);
        parts.forEach(tag => {
          if (!this.kindTags.includes(tag)) {
            this.kindTags.push(tag);
          }
        });
      }
      this.tagInputVisible = false;
      this.tagInputValue = "";
    },
    removeKindTag(index) {
      this.kindTags.splice(index, 1);
    },
    onPresetRuleChange(val) {
      if (val) {
        this.$set(this.form, "tocUrl", val);
      }
    },
    previewChapterList() {
      if (this.previewLoading) return;
      // Use original bookUrl/originName so backend reads the existing file on disk
      const payload = {
        ...this.originalBook,
        tocUrl: (this.form.tocUrl || "").trim()
      };
      this.previewLoading = true;
      Axios.post(this.api + "/getChapterListByRule", payload, {
        timeout: 60000
      }).then(
        res => {
          this.previewLoading = false;
          if (res.data.isSuccess && res.data.data) {
            this.previewChapters = res.data.data.chapters || [];
            if (
              !this.form.tocUrl &&
              res.data.data.book &&
              res.data.data.book.tocUrl
            ) {
              this.$set(this.form, "tocUrl", res.data.data.book.tocUrl);
            }
            this.$message.success(
              `预览成功，共解析到 ${this.previewChapters.length} 章`
            );
          }
        },
        error => {
          this.previewLoading = false;
          this.$message.error(
            "刷新目录预览失败 " + (error && error.toString())
          );
        }
      );
    },
    validateForm() {
      const name = (this.form.name || "").trim();
      const author = (this.form.author || "").trim();
      if (!name) {
        this.$message.error("书籍名称不能为空");
        return false;
      }
      if (INVALID_NAME_REGEX.test(name) || name.includes("..")) {
        this.$message.error(
          '书籍名称不能包含 \\ / : * ? " < > | 或 .. 等特殊路径字符'
        );
        return false;
      }
      if (INVALID_NAME_REGEX.test(author) || author.includes("..")) {
        this.$message.error(
          '作者名称不能包含 \\ / : * ? " < > | 或 .. 等特殊路径字符'
        );
        return false;
      }
      if (author.endsWith(".")) {
        this.$message.error("作者名称不能以英文句点结尾");
        return false;
      }
      return true;
    },
    async submitEdit() {
      if (this.saving) return;
      if (this.tagInputVisible && this.tagInputValue.trim()) {
        this.confirmKindTag();
      }
      if (!this.validateForm()) return;

      const groupMask = this.selectedGroups.reduce((acc, id) => acc | id, 0);
      const kindStr = this.kindTags.join(",");
      const trimmedName = (this.form.name || "").trim();
      const trimmedAuthor = (this.form.author || "").trim();

      if (this.isAdd) {
        const res = await this.$confirm(
          "加入书架之后才能编辑书籍信息, 是否加入书架?",
          "提示",
          {
            confirmButtonText: "确定",
            cancelButtonText: "取消",
            type: "warning"
          }
        ).catch(() => false);
        if (!res) return;

        const bookToSave = {
          ...this.form,
          name: trimmedName,
          author: trimmedAuthor,
          group: groupMask,
          kind: kindStr
        };
        this.saving = true;
        Axios.post(this.api + "/saveBook", bookToSave).then(
          resp => {
            this.saving = false;
            if (resp.data.isSuccess) {
              this.$message.success("加入书架成功");
              this.$root.$children[0].loadBookShelf(true);
              this.$emit("setShow", false);
              if (this.onSuccess) {
                this.onSuccess(resp.data.data);
              }
            }
          },
          error => {
            this.saving = false;
            this.$message.error("加入书架失败 " + (error && error.toString()));
          }
        );
        return;
      }

      const payload = {
        oldBookUrl: this.originalBook.bookUrl,
        name: trimmedName,
        author: trimmedAuthor,
        group: groupMask,
        kind: kindStr,
        intro: this.form.intro || "",
        customCoverUrl: this.form.customCoverUrl || ""
      };
      if (this.isShowTocRule) {
        payload.tocUrl = (this.form.tocUrl || "").trim();
      }

      this.saving = true;
      Axios.post(this.api + "/updateBookInfo", payload, {
        timeout: 120000
      }).then(
        async resp => {
          this.saving = false;
          if (resp.data.isSuccess) {
            await this.$root.$children[0].handleBookInfoUpdated(resp.data.data);
            this.$emit("setShow", false);
            if (this.onSuccess) {
              this.onSuccess(resp.data.data);
            }
          }
        },
        error => {
          this.saving = false;
          this.$message.error("修改书籍失败 " + (error && error.toString()));
        }
      );
    },
    openRawJsonEditor() {
      const targetBook = { ...this.originalBook };
      const isAdd = this.isAdd;
      const onSuccess = this.onSuccess;
      this.$emit("setShow", false);
      this.$nextTick(() => {
        eventBus.$emit("editBookJson", targetBook, isAdd, onSuccess);
      });
    }
  }
};
</script>

<style lang="stylus" scoped>
.book-edit-container {
  overflow-y: auto;
  padding-right: 4px;
}

.edit-header {
  display: flex;
  flex-direction: row;
  align-items: flex-start;

  .cover-box {
    position: relative;
    width: 86px;
    height: 116px;
    flex-shrink: 0;
    border-radius: 4px;
    overflow: hidden;
    cursor: pointer;
    border: 1px solid rgba(0, 0, 0, 0.08);

    .cover-img {
      width: 100%;
      height: 100%;
      display: block;
    }

    .cover-mask {
      position: absolute;
      left: 0;
      right: 0;
      bottom: 0;
      height: 24px;
      line-height: 24px;
      text-align: center;
      font-size: 12px;
      color: #fff;
      background: rgba(0, 0, 0, 0.55);
    }
  }

  .basic-fields {
    flex: 1;
    margin-left: 16px;
    min-width: 0;

    .field-row {
      display: flex;
      align-items: center;
      margin-bottom: 10px;

      .field-label {
        width: 48px;
        flex-shrink: 0;
        font-size: 13px;
      }

      .el-input,
      .group-select {
        flex: 1;
      }

      .inline-action-btn {
        margin-left: 6px;
        padding: 0 4px;
        flex-shrink: 0;
      }
    }

    .cover-actions {
      margin-top: -4px;
      padding-left: 48px;

      .reset-cover-btn {
        padding: 0;
        font-size: 12px;
      }
    }
  }
}

.rename-notice {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 8px 10px;
  margin-top: 8px;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.5;
  background: rgba(64, 158, 255, 0.1);
  color: #409eff;

  i {
    margin-top: 2px;
    flex-shrink: 0;
  }

  code {
    padding: 0 4px;
    border-radius: 3px;
    background: rgba(64, 158, 255, 0.14);
    font-family: Consolas, Monaco, monospace;
    word-break: break-all;
  }
}

.section-block {
  margin-top: 14px;

  .section-title {
    font-size: 13px;
    font-weight: 600;
    margin-bottom: 6px;
  }

  .section-title-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 6px;

    .section-title {
      margin-bottom: 0;
    }
  }
}

.tag-editor {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;

  .kind-tag {
    margin: 0;
  }

  .tag-input {
    width: 130px;
  }

  .add-tag-btn {
    height: 24px;
    line-height: 22px;
    padding: 0 8px;
  }
}

.toc-rule-controls {
  display: flex;
  flex-direction: column;
  gap: 8px;

  .rule-select {
    width: 100%;
  }
}

.rule-tip {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 6px;
  font-size: 12px;
  color: #e6a23c;
}

.chapter-preview {
  margin-top: 10px;
  border: 1px solid rgba(128, 128, 128, 0.25);
  border-radius: 4px;
  padding: 8px 10px;

  .chapter-preview-title {
    font-size: 12px;
    font-weight: 600;
    margin-bottom: 6px;
  }

  .chapter-preview-list {
    max-height: 180px;
    overflow-y: auto;
    font-size: 12px;
    line-height: 1.6;

    p {
      margin: 2px 0;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .more-chapters-tip {
      opacity: 0.7;
      text-align: center;
      margin-top: 6px;
    }
  }
}

.float-left {
  float: left;
}
</style>
